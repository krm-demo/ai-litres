package org.krmdemo.litres;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Every rule of the closed shelf: which books are on it, who sees which, and the mark of the last download. It reads the
 * books and never changes them.
 */
final class Shelf {

    /** A file to give away: its key in the bucket and the name it gets on the computer of the reader. */
    record BookFile(String s3Key, String name) {
    }

    /**
     * What the page shows: the books that nobody has got yet, those already downloaded or sent by email, and for the owner the
     * files that match no book.
     */
    record Contents(List<Map<String, Object>> fresh, List<Map<String, Object>> taken, List<Map<String, Object>> files) {
    }

    /** The books as they were at this version of their table. */
    private record Books(String version, Map<String, Map<String, Object>> byId) {
    }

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
     * The newest file first, and among the books already taken the last one taken. A book with several files stands here once,
     * with its newest one.
     */
    Contents contents(boolean owner) {
        Map<String, Map<String, Object>> known = books();
        Map<String, String> downloads = shelf.downloads();
        Map<String, Map<String, Object>> onShelf = new LinkedHashMap<>();
        List<Map<String, Object>> unknown = new ArrayList<>();
        for (Map<String, Object> file : shelf.files().stream().sorted(NEWEST).toList()) {
            Map<String, Object> book = known.get(text(file, "litresId"));
            if (book != null && (owner || isPublic(book))) {
                onShelf.computeIfAbsent(text(book, "id"), id -> view(book, downloads.get(id)));
            } else if (book == null && owner) {
                unknown.add(file);
            }
        }
        return new Contents(onShelf.values().stream().filter(b -> !taken(b)).toList(),
            onShelf.values().stream().filter(Shelf::taken)
                .sorted(Comparator.comparing((Map<String, Object> b) -> text(b, "takenAt")).reversed()).toList(), unknown);
    }

    /** Whether a book needs no attention any more: it goes down the page, and its button is quiet. */
    private static boolean taken(Map<String, Object> view) {
        return view.get("takenAt") != null;
    }

    private static Map<String, Object> view(Map<String, Object> book, String downloadedAt) {
        Map<String, Object> out = new HashMap<>();
        for (String field : List.of("id", "title", "authors", "cover")) {
            out.put(field, book.get(field));
        }
        out.put("review", book.getOrDefault("review_ru", book.get("gist")));
        out.put("hidden", !isPublic(book));
        String sent = sent(book);
        out.put("sent", sent == null ? null : DAY.format(LocalDate.parse(sent)));
        // Both begin with the date, year first, so the later one is the greater text. An emailed book counts as downloaded.
        out.put("takenAt", Stream.of(sent, downloadedAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null));
        out.put("downloadedAt", downloadedAt);
        out.put("downloaded", downloadedAt == null ? null : TIME.format(Instant.parse(downloadedAt)));
        return out;
    }

    /** The day when the owner last sent the book by email, or {@code null}; to whom stays with the owner. */
    private static String sent(Map<String, Object> book) {
        return !(book.get("sent") instanceof List<?> list) ? null : list.stream()
            .map(s -> s instanceof Map<?, ?> m && m.get("date") instanceof String date ? date : null).filter(Objects::nonNull)
            .max(Comparator.naturalOrder()).orElse(null);
    }

    /**
     * The file of a book; a book that the caller may not see answers like one that does not exist.
     *
     * @param counts whether to remember this download, in place of the one before
     */
    BookFile download(boolean owner, String bookId, boolean counts) {
        Map<String, Object> file = shelf.files().stream().filter(f -> bookId.equals(f.get("litresId"))).min(NEWEST)
            .filter(f -> store.get(bookId).filter(b -> owner || isPublic(b)).isPresent())
            .orElseThrow(Shelf::noSuchBook);
        if (counts) {
            shelf.downloaded(bookId, clock.get());
        }
        return new BookFile(text(file, "s3Key"), name(file));
    }

    /** A file that matches no book: only for the owner, and without a mark. */
    BookFile file(boolean owner, String sha256) {
        return shelf.files().stream().filter(f -> owner && sha256.equals(f.get("sha256"))).findFirst()
            .map(f -> new BookFile(text(f, "s3Key"), name(f))).orElseThrow(Shelf::noSuchBook);
    }

    /** Forgets the download of a book, as if it had never happened. */
    void reset(boolean owner, String bookId) {
        if (!owner) {
            throw new Refusal(403, "Сбросить отметку может только владелец полки.");
        }
        if (bookId.isEmpty()) {
            throw noSuchBook();
        }
        shelf.reset(bookId);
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
                kept.keySet().retainAll(List.of("id", "title", "authors", "review_ru", "gist", "cover", "sent", "is_public"));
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
