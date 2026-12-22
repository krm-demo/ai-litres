package org.krmdemo.litres;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The core library: every rule about finding, showing and changing books. REST, the HTML pages and a future MCP
 * server only call it, so they cannot give different answers.
 *
 * <p>Books are hidden unless {@code is_public} is true: for an anonymous caller a hidden book does not exist.
 */
public final class Library {

    /** What to list; a {@code null} filter is not applied. */
    public record Filter(String q, String title, String author, String genre, String series, Integer year,
                         String status) {
    }

    /** One page of a list. {@code total} counts all matches, {@code exact} is false when they needed typos forgiven. */
    public record Page(int total, int offset, int limit, boolean exact, List<Map<String, Object>> books) {
    }

    static final int MAX_LIMIT = 200;
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_IMPORT = 500;
    /** Another running copy of the Lambda sees a change at the latest after this time. */
    static final Duration CACHE = Duration.ofSeconds(30);

    private static final int IMPORT_THREADS = 16;
    /** Fields only the owner sees, even on a public book. */
    private static final Set<String> OWNER_ONLY = Set.of("download_links", "is_public");

    private record Snapshot(Instant until, List<Map<String, Object>> books) {
    }

    private record Hit(int score, Map<String, Object> book) {
    }

    private final BookStore store;
    private final Supplier<Instant> clock;
    private volatile Snapshot snapshot;

    public Library(BookStore store, Supplier<Instant> clock) {
        this.store = store;
        this.clock = clock;
    }

    /** One book, or 404: the same answer for a hidden book and for one that does not exist. */
    public Map<String, Object> get(Caller caller, String id) {
        return store.get(BookFields.id(id))
            .filter(b -> visible(caller, b))
            .map(b -> view(caller, b))
            .orElseThrow(() -> new Refusal(404, "no book with id " + id));
    }

    /** Books by filters: the best matches first when words are searched, otherwise the newest purchases first. */
    public Page list(Caller caller, Filter f, int offset, int limit) {
        if (limit < 1 || limit > MAX_LIMIT || offset < 0) {
            throw new Refusal(400, "limit must be from 1 to " + MAX_LIMIT + " and offset 0 or more");
        }
        if (f.status() != null && !BookFields.STATUSES.contains(f.status())) {
            throw new Refusal(400, "status must be one of " + BookFields.STATUSES.stream().sorted().toList());
        }
        List<Hit> hits = new ArrayList<>();
        for (Map<String, Object> stored : all()) {
            if (!visible(caller, stored)) {
                continue;
            }
            Map<String, Object> b = view(caller, stored);
            if (f.status() != null && !f.status().equals(b.get("status"))
                || f.year() != null && !f.year().equals(purchaseYear(b))) {
                continue;
            }
            int score = score(f, b);
            if (score != TextMatch.NONE) {
                hits.add(new Hit(score, b));
            }
        }
        // When some books match as written, those with typos are only noise.
        boolean exact = hits.isEmpty() || hits.stream().anyMatch(h -> h.score() < TextMatch.SIMILAR);
        if (exact) {
            hits.removeIf(h -> h.score() >= TextMatch.SIMILAR);
        }
        hits.sort(Comparator.comparingInt(Hit::score)
            .thenComparing(h -> text(h.book(), "purchased_at"), Comparator.reverseOrder())
            .thenComparing(h -> text(h.book(), "id")));
        List<Map<String, Object>> page = hits.stream().skip(offset).limit(limit).map(Hit::book).toList();
        return new Page(hits.size(), offset, limit, exact, page);
    }

    /** Totals of all books, or of those bought in one year. */
    public Map<String, Object> stats(Caller caller, Integer year) {
        List<Map<String, Object>> books = all().stream()
            .filter(b -> visible(caller, b))
            .map(b -> view(caller, b))
            .filter(b -> year == null || year.equals(purchaseYear(b)))
            .toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("year", year);
        out.put("total", books.size());
        out.put("by_status", count(books, b -> List.of(b.get("status"))));
        out.put("by_purchase_year", count(books, b ->
            List.of(purchaseYear(b) == null ? "unknown" : purchaseYear(b).toString())));
        out.put("top_authors", top(count(books, b -> texts(b, "authors"))));
        out.put("top_genres", top(count(books, b -> texts(b, "genres"))));
        return out;
    }

    /** Adds a book. The id is the given one, else the litres id, else a new one. */
    public Map<String, Object> create(Caller caller, Map<?, ?> input) {
        owner(caller);
        Map<String, Object> book = withId(known(BookFields.check(input)), true);
        if (!store.create(book)) {
            throw new Refusal(409, "a book with id " + book.get("id") + " is already there");
        }
        snapshot = null;
        return view(caller, book);
    }

    /** Changes only the given fields; {@code null} clears a field. */
    public Map<String, Object> update(Caller caller, String id, Map<?, ?> input) {
        owner(caller);
        BookFields.id(id);
        Map<String, Object> fields = BookFields.check(input);
        if (fields.containsKey("id")) {
            throw new Refusal(400, "id cannot be changed");
        }
        if (fields.containsKey("title") && fields.get("title") == null) {
            throw new Refusal(400, "title cannot be cleared");
        }
        if (fields.isEmpty()) {
            throw new Refusal(400, "no fields to change");
        }
        Set<String> remove = new HashSet<>(fields.keySet());
        Map<String, Object> set = known(fields);
        remove.removeAll(set.keySet());
        Map<String, Object> book = store.update(id, set, remove)
            .orElseThrow(() -> new Refusal(404, "no book with id " + id));
        snapshot = null;
        return view(caller, book);
    }

    public void delete(Caller caller, String id) {
        owner(caller);
        if (!store.delete(BookFields.id(id))) {
            throw new Refusal(404, "no book with id " + id);
        }
        snapshot = null;
    }

    /**
     * Adds or refreshes many books. Only the fields in the input are written, and unknown ({@code null}) ones are
     * skipped, so a second import keeps what the owner recorded by hand. A wrong book is reported, the others are saved.
     */
    public Map<String, Object> importBooks(Caller caller, List<?> input) {
        owner(caller);
        if (input.size() > MAX_IMPORT) {
            throw new Refusal(413, "at most " + MAX_IMPORT + " books at once, got " + input.size());
        }
        List<Map<String, Object>> rejected = new ArrayList<>();
        List<Map<String, Object>> books = new ArrayList<>();
        Set<Object> ids = new HashSet<>();
        for (int i = 0; i < input.size(); i++) {
            try {
                if (!(input.get(i) instanceof Map<?, ?> m)) {
                    throw new Refusal(400, "a book must be a JSON object");
                }
                Map<String, Object> book = withId(known(BookFields.check(m)), false);
                if (!ids.add(book.get("id"))) {
                    throw new Refusal(400, "id " + book.get("id") + " is twice in the list");
                }
                books.add(book);
            } catch (Refusal r) {
                Map<String, Object> problem = new LinkedHashMap<>();
                problem.put("index", i);
                problem.put("litres_id", input.get(i) instanceof Map<?, ?> m ? m.get("litres_id") : null);
                problem.put("error", r.getMessage());
                rejected.add(problem);
            }
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(IMPORT_THREADS, Thread.ofVirtual().factory())) {
            List<Future<?>> saves = new ArrayList<>();
            books.forEach(b -> saves.add(pool.submit(() -> store.merge(b))));
            for (Future<?> save : saves) {
                save.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("import interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("saving a book failed", e.getCause());
        } finally {
            snapshot = null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", books.size());
        out.put("rejected", rejected);
        return out;
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static void owner(Caller caller) {
        if (caller != Caller.OWNER) {
            throw new Refusal(401, "only the owner may change the library: send the key as 'Authorization: Bearer KEY'");
        }
    }

    private List<Map<String, Object>> all() {
        Snapshot s = snapshot;
        Instant now = clock.get();
        if (s == null || !now.isBefore(s.until())) {
            s = new Snapshot(now.plus(CACHE), store.all());
            snapshot = s;
        }
        return s.books();
    }

    private static boolean visible(Caller caller, Map<String, Object> book) {
        return caller == Caller.OWNER || Boolean.TRUE.equals(book.get("is_public"));
    }

    /** A book as the caller sees it: every field in one order, an unknown one as null, status and format filled in. */
    private static Map<String, Object> view(Caller caller, Map<String, Object> book) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String field : BookFields.TYPES.keySet()) {
            if (caller == Caller.OWNER || !OWNER_ONLY.contains(field)) {
                out.put(field, book.get(field));
            }
        }
        out.computeIfAbsent("status", k -> status(book));
        // art_type 1 is an audiobook at litres; the other types are texts.
        out.computeIfAbsent("format", k -> Objects.equals(book.get("art_type"), 1L) ? "audiobook" : "ebook");
        out.computeIfAbsent("source", k -> book.get("litres_id") == null ? null : "litres");
        if (caller == Caller.OWNER) {
            out.put("is_public", Boolean.TRUE.equals(book.get("is_public")));
        }
        return out;
    }

    /** What the owner recorded wins; otherwise the reading progress of litres tells it. */
    private static String status(Map<String, Object> book) {
        if (Boolean.TRUE.equals(book.get("is_finished"))) {
            return "finished";
        }
        return book.get("read_percent") instanceof Long p && p > 0 ? "reading" : "unread";
    }

    private static int score(Filter f, Map<String, Object> b) {
        List<String> titles = new ArrayList<>(List.of(text(b, "title"), text(b, "title_alt")));
        int score = 0;
        if (f.q() != null) {
            List<String> everything = new ArrayList<>(titles);
            everything.addAll(texts(b, "authors"));
            everything.addAll(texts(b, "series"));
            score = add(score, best(f.q(), List.of(String.join(" ", everything))));
        }
        if (f.title() != null) {
            score = add(score, best(f.title(), titles));
        }
        if (f.author() != null) {
            score = add(score, best(f.author(), texts(b, "authors")));
        }
        if (f.genre() != null) {
            score = add(score, best(f.genre(), texts(b, "genres")));
        }
        if (f.series() != null) {
            score = add(score, best(f.series(), texts(b, "series")));
        }
        return score;
    }

    private static int add(int a, int b) {
        return a == TextMatch.NONE || b == TextMatch.NONE ? TextMatch.NONE : a + b;
    }

    private static int best(String query, List<String> texts) {
        List<String> words = TextMatch.words(query);
        if (words.isEmpty()) {
            throw new Refusal(400, "nothing to search for in: " + query);
        }
        return texts.stream().mapToInt(t -> TextMatch.score(words, TextMatch.words(t)))
            .filter(s -> s != TextMatch.NONE).min().orElse(TextMatch.NONE);
    }

    private static Map<String, Object> known(Map<String, Object> fields) {
        Map<String, Object> out = new LinkedHashMap<>(fields);
        out.values().removeIf(Objects::isNull);
        return out;
    }

    private static Map<String, Object> withId(Map<String, Object> book, boolean mayInvent) {
        if (book.get("title") == null) {
            throw new Refusal(400, "a book needs a title");
        }
        if (book.get("id") == null) {
            if (book.get("litres_id") == null && !mayInvent) {
                throw new Refusal(400, "a book needs litres_id or id");
            }
            book.put("id", book.get("litres_id") == null ? UUID.randomUUID().toString() : book.get("litres_id").toString());
        }
        return book;
    }

    private static Integer purchaseYear(Map<String, Object> book) {
        return book.get("purchased_at") instanceof String s ? Integer.valueOf(s.substring(0, 4)) : null;
    }

    private static String text(Map<String, Object> book, String field) {
        return book.get(field) instanceof String s ? s : "";
    }

    private static List<String> texts(Map<String, Object> book, String field) {
        return book.get(field) instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
    }

    private static Map<String, Integer> count(List<Map<String, Object>> books, Function<Map<String, Object>, List<?>> keys) {
        Map<String, Integer> out = new TreeMap<>();
        books.forEach(b -> keys.apply(b).forEach(k -> out.merge(k.toString(), 1, Integer::sum)));
        return out;
    }

    private static Map<String, Integer> top(Map<String, Integer> counts) {
        return counts.entrySet().stream()
            .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
            .limit(10)
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }
}
