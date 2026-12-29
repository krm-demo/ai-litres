package org.krmdemo.litres;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Every rule of the closed shelf: which books are on it, in which order, who sees which, the history of the downloads, the
 * mark that comes from it, and the visits. In a book it changes only {@code recommended}.
 */
final class Shelf {

    /** A file to give away: its key in the bucket and the name it gets on the computer of the reader. */
    record BookFile(String s3Key, String name) {
    }

    /** What the page shows: the books in the order of the public site, and for the owner the files that match no book. */
    record Contents(List<Map<String, Object>> books, List<Map<String, Object>> files) {
    }

    /** The books as they were at this version of their table. */
    private record Books(String version, Map<String, Map<String, Object>> byId) {
    }

    /** So long a downloaded book stays in the list of those that were not downloaded. */
    static final Duration RECENTLY = Duration.ofDays(1);
    /** The visits are shown for so many days, and a day begins where that of the shared visit counter does. */
    private static final int DAYS = 92;
    private static final ZoneId ZONE = ZoneId.of("America/New_York");
    /** The fields of a book that the shelf needs. */
    private static final List<String> FIELDS = List.of("id", "title", "authors", "review_ru", "review_en", "gist", "cover", "sent", "is_public",
        "url", "recommended", "purchased_at", "on_sale_at", "publication_date", "date_written_at");
    private static final Comparator<Map<String, Object>> NEWEST =
        Comparator.comparing((Map<String, Object> f) -> text(f, "fileDate")).thenComparing(f -> text(f, "sha256")).reversed();

    private final BookStore store;
    private final ShelfStore shelf;
    private final Supplier<Instant> clock;
    private volatile Books books;

    Shelf(BookStore store, ShelfStore shelf, Supplier<Instant> clock) {
        this.store = store;
        this.shelf = shelf;
        this.clock = clock;
    }

    /** Reads the books ahead of the first request. */
    void warmUp() {
        books();
    }

    /**
     * The books that have a file, each one once.
     *
     * @param names the name of a reader by the address, or {@code null}
     */
    Contents contents(boolean owner, Function<String, String> names) {
        Map<String, Map<String, Object>> known = books();
        Map<String, List<Map<String, Object>>> downloads = shelf.downloads().stream()
            .collect(Collectors.groupingBy(d -> text(d, "bookId")));
        Map<String, Map<String, Object>> onShelf = new HashMap<>();
        List<Map<String, Object>> unknown = new ArrayList<>();
        for (Map<String, Object> file : shelf.files().stream().sorted(NEWEST).toList()) {
            Map<String, Object> book = known.get(text(file, "litresId"));
            if (book != null && (owner || isPublic(book))) {
                onShelf.put(text(book, "id"), book);
            } else if (book == null && owner) {
                unknown.add(file);
            }
        }
        return new Contents(onShelf.values().stream().sorted(Library.NEWEST)
            .map(book -> view(owner, book, downloads.getOrDefault(text(book, "id"), List.of()), names)).toList(), unknown);
    }

    /** A download makes the mark when it came from a computer. */
    private static boolean counts(Map<String, Object> download) {
        return Boolean.TRUE.equals(download.get("computer"));
    }

    private Map<String, Object> view(boolean owner, Map<String, Object> book, List<Map<String, Object>> downloads,
                                     Function<String, String> names) {
        List<Map<String, Object>> marks = downloads.stream().filter(Shelf::counts).toList();
        Map<String, Object> last = marks.stream().max(Comparator.comparing(d -> text(d, "downloadedAt"))).orElse(null);
        String recently = ShelfStore.TIME.format(clock.get().minus(RECENTLY));
        boolean recent = last != null && text(last, "downloadedAt").compareTo(recently) > 0;
        String sent = sent(book);
        boolean downloaded = sent != null || last != null;
        Map<String, Object> out = new HashMap<>();
        for (String field : List.of("id", "title", "authors", "cover", "url")) {
            out.put(field, book.get(field));
        }
        out.put("review_ru", book.getOrDefault("review_ru", book.get("gist")));
        out.put("review_en", book.getOrDefault("review_en", out.get("review_ru")));
        out.put("hidden", !isPublic(book));
        out.put("recommended", Library.recommended(book));
        out.put("downloaded", downloaded);
        out.put("recent", recent);
        // Whether the book is shown when only those are asked for that were not downloaded: a recent one does not vanish at once.
        out.put("waiting", !downloaded || recent);
        out.put("sent", sent);
        out.put("history", !downloads.isEmpty());
        out.put("bought", !owner || text(book, "purchased_at").isEmpty() ? null : text(book, "purchased_at"));
        out.put("markedAt", last == null ? null : text(last, "downloadedAt"));
        out.put("who", last == null ? null : who(owner, text(last, "email"), names));
        out.put("device", last == null ? null : device(text(last, "userAgent")));
        return out;
    }

    /** The name from the configuration, for the one who looks with a mark; without one the address, which only the owner sees. */
    private static String who(boolean owner, String email, Function<String, String> names) {
        String name = names.apply(email);
        return name != null ? name : owner && !email.isEmpty() ? email : null;
    }

    /** What a browser says about itself, in plain words: {@code Windows, Chrome}; {@code null} when it says nothing known. */
    static String device(String userAgent) {
        String device = Stream.of("iPhone", "iPad", "Kindle", "Android", "Windows", "Macintosh", "CrOS", "Linux")
            .filter(userAgent::contains).findFirst().map(d -> d.replace("Macintosh", "Mac").replace("CrOS", "Chromebook")).orElse(null);
        // Most browsers also name Chrome and Safari, so those come last. On an iPhone Chrome is CriOS and Firefox is FxiOS.
        String browser = Stream.of("YaBrowser", "SamsungBrowser", "Edg", "OPR", "Firefox", "FxiOS", "CriOS", "Chrome", "Safari")
            .filter(userAgent::contains).findFirst().map(b -> switch (b) {
                case "YaBrowser" -> "Yandex";
                case "SamsungBrowser" -> "Samsung Internet";
                case "Edg" -> "Edge";
                case "OPR" -> "Opera";
                case "FxiOS" -> "Firefox";
                case "CriOS" -> "Chrome";
                default -> b;
            }).orElse(null);
        return device == null ? browser : browser == null ? device : device + ", " + browser;
    }

    /** The day when the owner last sent the book by email, or {@code null}; to whom stays with the owner. */
    private static String sent(Map<String, Object> book) {
        return !(book.get("sent") instanceof List<?> list) ? null : list.stream()
            .map(s -> s instanceof Map<?, ?> m && m.get("date") instanceof String date ? date : null).filter(Objects::nonNull)
            .max(Comparator.naturalOrder()).orElse(null);
    }

    /**
     * The file of a book; a book that the caller may not see answers like one that does not exist. Every download gets into the
     * history.
     *
     * @param computer whether it makes the mark: from a computer the file goes to the Kindle
     * @param from     who asks and from where: {@code email}, {@code googleId}, {@code ip}, {@code userAgent}
     */
    BookFile download(boolean owner, String bookId, boolean computer, Map<String, String> from) {
        BookFile file = find(owner, bookId);
        Map<String, Object> more = new HashMap<>(from);
        more.put("computer", computer);
        shelf.downloaded(bookId, clock.get(), more);
        return file;
    }

    /** The same file, but nothing gets into the history. */
    BookFile find(boolean owner, String bookId) {
        return shelf.files().stream().filter(f -> bookId.equals(f.get("litresId"))).min(NEWEST)
            .filter(f -> store.get(bookId).filter(b -> owner || isPublic(b)).isPresent())
            .map(f -> new BookFile(text(f, "s3Key"), name(f))).orElseThrow(Shelf::noSuchBook);
    }

    /** A file that matches no book: only for the owner, and without a mark. */
    BookFile file(boolean owner, String sha256) {
        return shelf.files().stream().filter(f -> owner && sha256.equals(f.get("sha256"))).findFirst()
            .map(f -> new BookFile(text(f, "s3Key"), name(f))).orElseThrow(Shelf::noSuchBook);
    }

    /** The history of the shelf: every downloaded book that the caller may see, the last downloaded one first. */
    List<Map<String, Object>> history(boolean owner, Function<String, String> names) {
        Map<String, Map<String, Object>> known = books();
        Map<String, List<Map<String, Object>>> downloads = shelf.downloads().stream()
            .filter(d -> known.containsKey(text(d, "bookId")) && (owner || isPublic(known.get(text(d, "bookId")))))
            .sorted(Comparator.comparing((Map<String, Object> d) -> text(d, "downloadedAt")).reversed())
            .collect(Collectors.groupingBy(d -> text(d, "bookId"), LinkedHashMap::new, Collectors.toList()));
        return downloads.entrySet().stream().map(e -> past(owner, known.get(e.getKey()), e.getValue(), names)).toList();
    }

    /** The history of one book. */
    Map<String, Object> history(boolean owner, String bookId, Function<String, String> names) {
        Map<String, Object> book = Optional.of(bookId).filter(id -> !id.isEmpty()).flatMap(store::get)
            .filter(b -> owner || isPublic(b)).orElseThrow(Shelf::noSuchBook);
        return past(owner, book, shelf.downloads(bookId), names);
    }

    /** The readers see when and who; the account, the device and the IP address are for the owner only. */
    private static Map<String, Object> past(boolean owner, Map<String, Object> book, List<Map<String, Object>> downloads,
                                            Function<String, String> names) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> d : downloads) {
            Map<String, Object> row = new HashMap<>(owner ? d : Map.of("downloadedAt", d.get("downloadedAt")));
            row.put("marked", counts(d));
            row.put("who", who(owner, text(d, "email"), names));
            row.put("device", owner ? device(text(d, "userAgent")) : null);
            rows.add(row);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("id", text(book, "id"));
        out.put("title", text(book, "title"));
        out.put("sent", sent(book));
        out.put("downloads", rows);
        return out;
    }

    /** Somebody from the list of readers opened the list of the books. */
    void visited(String email, String userAgent) {
        Map<String, Object> more = new HashMap<>();
        more.put("email", email);
        more.put("device", device(userAgent));
        shelf.visited(clock.get(), more);
    }

    /**
     * How many times everybody on the list of readers opened the list of the books: {@code today}, {@code since} (the day from
     * which on the visits have names, or {@code null}), and the {@code readers}, each one with the visits by day. The visits of
     * the owner, and from which device somebody came, are for the owner only. So is {@code before}, the visits from before
     * there were names: the shared counter has them, and nothing in it tells those of the owner from the others.
     */
    Map<String, Object> visits(boolean owner, ShelfConfig config, Function<String, String> names) {
        LocalDate today = LocalDate.ofInstant(clock.get(), ZONE);
        // Somebody who is not on the list any more has no name, so all of them are one line.
        Map<String, List<Map<String, Object>>> visits = lately(today).stream()
            .collect(Collectors.groupingBy(v -> {
                String mailbox = ShelfConfig.mailbox(text(v, "email"));
                return config.people().containsKey(mailbox) ? mailbox : "";
            }));
        List<Map<String, Object>> readers = new ArrayList<>();
        config.people().forEach((mailbox, person) -> {
            boolean own = person.role() == ShelfConfig.Role.OWNER;
            if (owner || !own) {
                readers.add(visitor(owner, own, who(owner, mailbox, names), visits.getOrDefault(mailbox, List.of())));
            }
        });
        if (visits.containsKey("")) {
            Map<String, Object> former = visitor(owner, false, null, visits.get(""));
            former.put("former", true);
            readers.add(former);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("today", today.toString());
        out.put("since", shelf.firstVisit().map(at -> LocalDate.ofInstant(at, ZONE).toString()).orElse(null));
        out.put("before", owner);
        out.put("readers", readers);
        return out;
    }

    /** The visits of all readers together by day, without the owner: {@code today} and {@code rows}, as the shared counter answers. */
    Map<String, Object> visits(ShelfConfig config) {
        LocalDate today = LocalDate.ofInstant(clock.get(), ZONE);
        Map<String, Long> days = lately(today).stream()
            .filter(v -> !config.role(text(v, "email")).equals(Optional.of(ShelfConfig.Role.OWNER)))
            .collect(Collectors.groupingBy(Shelf::day, TreeMap::new, Collectors.counting()));
        return Map.of("today", today.toString(),
            "rows", days.entrySet().stream().map(d -> Map.of("day", d.getKey(), "n", d.getValue())).toList());
    }

    private List<Map<String, Object>> lately(LocalDate today) {
        return shelf.visits(today.minusDays(DAYS - 1).atStartOfDay(ZONE).toInstant());
    }

    private static String day(Map<String, Object> visit) {
        return LocalDate.ofInstant(Instant.parse(text(visit, "downloadedAt")), ZONE).toString();
    }

    /** @param visits those of one reader, the first one first */
    private static Map<String, Object> visitor(boolean owner, boolean own, String name, List<Map<String, Object>> visits) {
        Map<String, Object> last = visits.isEmpty() ? Map.of() : visits.getLast();
        Map<String, Object> out = new HashMap<>();
        out.put("name", name);
        out.put("own", own);
        out.put("last", last.get("downloadedAt"));
        out.put("device", owner ? last.get("device") : null);
        out.put("days", visits.stream().collect(Collectors.groupingBy(Shelf::day, TreeMap::new, Collectors.counting())));
        return out;
    }

    /** Deletes the history of a book, as if it had never been downloaded; that it was sent by email stays. */
    void clear(boolean owner, String bookId) {
        shelf.clear(existing(owner, bookId));
    }

    /** Changes whether a book is recommended: only the owner does it. */
    void recommend(boolean owner, String bookId, boolean recommended) {
        String id = existing(owner, bookId);
        Books b = books;
        String before = store.version();
        store.merge(Map.of("id", id, "recommended", recommended));
        store.changed();
        String after = store.version();
        // Nobody else changed anything meanwhile: the copy in memory gets this one change, instead of reading all books again.
        if (b != null && b.version().equals(before) && Long.parseLong(after) == Long.parseLong(before) + 1) {
            Map<String, Map<String, Object>> byId = new HashMap<>(b.byId());
            byId.computeIfPresent(id, (k, book) -> {
                Map<String, Object> changed = new HashMap<>(book);
                changed.put("recommended", recommended);
                return changed;
            });
            books = new Books(after, byId);
        }
    }

    private String existing(boolean owner, String bookId) {
        if (!owner) {
            throw new Refusal(403, "{{Это может только владелец полки.|Only the owner of the shelf can do this.}}");
        }
        if (bookId.isEmpty() || store.get(bookId).isEmpty()) {
            throw noSuchBook();
        }
        return bookId;
    }

    private static Refusal noSuchBook() {
        return new Refusal(404, "{{Такой книги на полке нет.|There is no such book on the shelf.}}");
    }

    /** The name that the file had on the computer of the owner: it has the real extension, .prc or .mobi. */
    private static String name(Map<String, Object> file) {
        String name = file.get("fileNames") instanceof List<?> names && !names.isEmpty()
            ? String.valueOf(names.getFirst()).replaceAll("[\\p{Cntrl}\"\\\\/:*?<>|]", "_") : "book";
        return name.toLowerCase().endsWith(".prc") || name.toLowerCase().endsWith(".mobi") ? name : name + ".mobi";
    }

    /** Every change through the library counts up the version of its table, so nothing is read twice in vain. */
    private Map<String, Map<String, Object>> books() {
        String version = store.version();
        Books b = books;
        if (b == null || !b.version().equals(version)) {
            Map<String, Map<String, Object>> byId = new HashMap<>();
            for (Map<String, Object> book : store.all()) {
                Map<String, Object> kept = new HashMap<>(book);
                kept.keySet().retainAll(FIELDS);
                byId.put(text(book, "id"), kept);
            }
            b = new Books(version, byId);
            books = b;
        }
        return b.byId();
    }

    private static boolean isPublic(Map<String, Object> book) {
        return Boolean.TRUE.equals(book.get("is_public"));
    }

    private static String text(Map<String, Object> item, String field) {
        return item.get(field) instanceof String s ? s : "";
    }
}
