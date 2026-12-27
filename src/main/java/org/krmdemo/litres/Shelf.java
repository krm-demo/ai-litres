package org.krmdemo.litres;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Every rule of the closed shelf: which books are on it, in which order, who sees which, the history of the downloads, and
 * the mark that comes from it. In a book it changes only {@code recommended}.
 */
final class Shelf {

    /** A file to give away: its key in the bucket and the name it gets on the computer of the reader. */
    record BookFile(String s3Key, String name) {
    }

    /**
     * What the page shows: the books in three parts, and for the owner the files that match no book. The parts are the
     * recommended books that nobody has got yet, the recommended ones already downloaded or sent by email, and all others.
     */
    record Contents(List<List<Map<String, Object>>> parts, List<Map<String, Object>> files) {
    }

    /** The books as they were at this version of their table. */
    private record Books(String version, Map<String, Map<String, Object>> byId) {
    }

    /** So long a downloaded book keeps its place, and stays in the list of those that were not downloaded. */
    static final Duration RECENTLY = Duration.ofDays(1);
    /** The last bought book first, then the last one on sale at litres, then the last written; an unknown date comes last. */
    private static final Comparator<Map<String, Object>> ORDER = Comparator
        .comparing((Map<String, Object> b) -> text(b, "purchased_at"))
        .thenComparing(b -> text(b, text(b, "on_sale_at").isEmpty() ? "publication_date" : "on_sale_at"))
        .thenComparing(b -> text(b, "date_written_at")).thenComparing(b -> text(b, "id")).reversed();
    /** The fields of a book that the shelf needs. */
    private static final List<String> FIELDS = List.of("id", "title", "authors", "review_ru", "gist", "cover", "sent", "is_public",
        "url", "recommended", "purchased_at", "on_sale_at", "publication_date", "date_written_at");
    private static final Comparator<Map<String, Object>> NEWEST =
        Comparator.comparing((Map<String, Object> f) -> text(f, "fileDate")).thenComparing(f -> text(f, "sha256")).reversed();
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    /** The page shows the time of the reader; this one is only for a browser without scripts. */
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm")
        .withZone(ZoneId.of("America/New_York"));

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
        List<List<Map<String, Object>>> parts = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (Map<String, Object> book : onShelf.values().stream().sorted(ORDER).toList()) {
            Map<String, Object> view = view(owner, book, downloads.getOrDefault(text(book, "id"), List.of()), names);
            parts.get((int) view.get("part")).add(view);
        }
        return new Contents(parts, unknown);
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
        boolean recommended = Library.recommended(book);
        // A recent download does not count here, or the book would jump away under the pointer.
        boolean settled = sent != null || marks.stream().anyMatch(d -> text(d, "downloadedAt").compareTo(recently) <= 0);
        boolean downloaded = sent != null || last != null;
        Map<String, Object> out = new HashMap<>();
        for (String field : List.of("id", "title", "authors", "cover", "url")) {
            out.put(field, book.get(field));
        }
        out.put("review", book.getOrDefault("review_ru", book.get("gist")));
        out.put("hidden", !isPublic(book));
        out.put("recommended", recommended);
        out.put("part", !recommended ? 2 : settled ? 1 : 0);
        out.put("downloaded", downloaded);
        out.put("recent", recent);
        // Whether the book stays when only those are asked for that were not downloaded.
        out.put("waiting", !downloaded || recent);
        out.put("sent", sent == null ? null : DAY.format(LocalDate.parse(sent)));
        out.put("history", !downloads.isEmpty());
        out.put("bought", !owner || text(book, "purchased_at").isEmpty() ? null
            : DAY.format(LocalDate.parse(text(book, "purchased_at").substring(0, 10))));
        out.put("markedAt", last == null ? null : text(last, "downloadedAt"));
        out.put("marked", last == null ? null : TIME.format(Instant.parse(text(last, "downloadedAt"))));
        out.put("who", last == null ? null : who(owner, text(last, "email"), names));
        out.put("device", last == null ? null : device(text(last, "userAgent")));
        return out;
    }

    /** The name from the configuration; without one the address, which only the owner sees. */
    private static String who(boolean owner, String email, Function<String, String> names) {
        String name = names.apply(email);
        return name != null ? name : owner && !email.isEmpty() ? email : null;
    }

    /** What a browser says about itself, in plain words: {@code Windows, Chrome}; {@code null} when it says nothing known. */
    static String device(String userAgent) {
        String device = Stream.of("iPhone", "iPad", "Kindle", "Android", "Windows", "Macintosh", "CrOS", "Linux")
            .filter(userAgent::contains).findFirst().map(d -> d.replace("Macintosh", "Mac").replace("CrOS", "Chromebook")).orElse(null);
        // Most browsers also name Chrome and Safari, so those come last.
        String browser = Stream.of("YaBrowser", "Edg", "OPR", "Firefox", "Chrome", "Safari").filter(userAgent::contains).findFirst()
            .map(b -> b.replace("YaBrowser", "Яндекс Браузер").replace("Edg", "Edge").replace("OPR", "Opera")).orElse(null);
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
        Map<String, Object> file = shelf.files().stream().filter(f -> bookId.equals(f.get("litresId"))).min(NEWEST)
            .filter(f -> store.get(bookId).filter(b -> owner || isPublic(b)).isPresent())
            .orElseThrow(Shelf::noSuchBook);
        Map<String, Object> more = new HashMap<>(from);
        more.put("computer", computer);
        shelf.downloaded(bookId, clock.get(), more);
        return new BookFile(text(file, "s3Key"), name(file));
    }

    /** A file that matches no book: only for the owner, and without a mark. */
    BookFile file(boolean owner, String sha256) {
        return shelf.files().stream().filter(f -> owner && sha256.equals(f.get("sha256"))).findFirst()
            .map(f -> new BookFile(text(f, "s3Key"), name(f))).orElseThrow(Shelf::noSuchBook);
    }

    /** The history of one book for the owner: its title, and its downloads with the last one first. */
    Map<String, Object> history(boolean owner, String bookId, Function<String, String> names) {
        Map<String, Object> book = owner && !bookId.isEmpty() ? store.get(bookId).orElseThrow(Shelf::noSuchBook) : null;
        if (book == null) {
            throw noSuchBook();
        }
        List<Map<String, Object>> downloads = new ArrayList<>();
        for (Map<String, Object> d : shelf.downloads(bookId)) {
            Map<String, Object> row = new HashMap<>(d);
            row.put("time", TIME.format(Instant.parse(text(d, "downloadedAt"))));
            row.put("name", names.apply(text(d, "email")));
            row.put("device", device(text(d, "userAgent")));
            downloads.add(row);
        }
        return Map.of("title", text(book, "title"), "downloads", downloads);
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
            throw new Refusal(403, "Это может только владелец полки.");
        }
        if (bookId.isEmpty() || store.get(bookId).isEmpty()) {
            throw noSuchBook();
        }
        return bookId;
    }

    private static Refusal noSuchBook() {
        return new Refusal(404, "Такой книги на полке нет.");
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
