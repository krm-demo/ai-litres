package org.krmdemo.litres;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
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
 * The core library: every rule about finding, showing and changing books. REST, the HTML pages and the MCP
 * server only call it, so they cannot give different answers.
 *
 * <p>Books are hidden unless {@code is_public} is true: for an anonymous caller a hidden book does not exist.
 */
public final class Library {

    /** Years from and to, both included; {@code null} means no limit on that side. */
    public record Range(Integer from, Integer to) {

        static final Range ANY = new Range(null, null);

        boolean overlaps(Integer first, Integer last) {
            return from == null && to == null
                || first != null && last != null && (from == null || last >= from) && (to == null || first <= to);
        }
    }

    /**
     * What to list; a {@code null} filter is not applied. {@code q} searches the context (see {@link ContextIndex}),
     * {@code epoch} is the time a book describes, {@code myReview} is whether the owner wrote a review of it.
     */
    public record Filter(String q, String title, String author, String genre, String series, String place, String event, Integer year,
                         String status, String format, String language, Boolean myReview, Range written, Range published,
                         Range epoch, String sort) {

        /** No filter at all. */
        static final Filter NONE = new Filter(null, null, null, null, null, null, null, null, null, null, null, null,
            Range.ANY, Range.ANY, Range.ANY, null);
    }

    /**
     * How well the books of a list match: as written, only with typos forgiven, or only most of a long description.
     */
    public enum Match { EXACT, SIMILAR, PARTIAL }

    /**
     * One page of a list. {@code total} counts all matches, {@code match} says how well they do,
     * {@code found} says by the id of a book which of its parts matched {@code q}.
     */
    public record Page(int total, int offset, int limit, Match match, List<Map<String, Object>> books,
                       Map<String, List<String>> found) {
    }

    /** Everything a browser needs to complete what is being typed without asking again. */
    public record Suggestions(String version, Map<String, Object> content) {
    }

    static final int MAX_LIMIT = 200;
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_IMPORT = 500;
    /** Reviews of readers on one page. */
    static final int REVIEWS = 50;
    /** Another running copy of the Lambda sees a change at the latest after this time. */
    static final Duration CACHE = Duration.ofSeconds(30);
    /** Everything is read again after this time, in case somebody changed the table past this service. */
    static final Duration FULL_CACHE = Duration.ofMinutes(10);
    /**
     * Orders of a list; without one the best matches come first when words are searched, else the last written reviews when
     * only the books with a review of the owner are asked for, else the newest purchases.
     */
    static final Set<String> SORTS = Set.of("rating", "bought", "written", "published", "title", "reviewed");

    private static final int IMPORT_THREADS = 16;
    /** Fields only the owner sees, even on a public book; {@code my_rating} is for everybody beside the owner's review. */
    static final Set<String> OWNER_ONLY = Set.of("download_links", "is_public", "description", "purchased_at", "status",
        "is_finished", "read_percent", "finished_on", "last_read_at", "my_rating", "sent", "recommended");
    /**
     * The order of the public site and of the closed shelf: the last bought book first; of those bought together the last
     * one on sale at litres, then the last written. An unknown date comes last.
     */
    static final Comparator<Map<String, Object>> NEWEST = Comparator
        .comparing((Map<String, Object> b) -> text(b, "purchased_at"))
        .thenComparing(b -> text(b, text(b, "on_sale_at").isEmpty() ? "publication_date" : "on_sale_at"))
        .thenComparing(b -> text(b, "date_written_at")).thenComparing(b -> text(b, "id")).reversed();
    /** Long fields that a list leaves out; one book has them. */
    static final Set<String> DETAILS = Set.of("description", "people", "keywords", "reader_words", "review_ru", "review_en");
    /** What people call the kinds of nature, so that "река Лена" finds the Lena. */
    private static final Map<String, String> NATURE = Map.of("river", "река river", "mountains", "горы mountains", "sea", "море sea",
        "lake", "озеро lake");
    /** A rating counts as if this many readers more had given the average one: 5.0 by two readers is not the best. */
    private static final int DOUBTING_READERS = 200;

    /** All books in memory; row {@code i} is book {@code i} of the index. */
    private record Snapshot(String version, Instant readAt, Instant until, List<Row> rows, ContextIndex index,
                            List<Map<String, Object>> authors) {

        Snapshot until(Instant later) {
            return new Snapshot(version, readAt, later, rows, index, authors);
        }
    }

    /** A book prepared for searching. */
    private record Row(Map<String, Object> stored, Map<String, Object> view, boolean isPublic, double rating,
                       Integer bought, Integer written, Integer published, List<List<String>> titles,
                       List<List<String>> authors, List<List<String>> series, List<List<String>> genres,
                       List<List<String>> places, List<List<String>> events) {
    }

    /** {@code relevance} grows for the context search, {@code distance} shrinks for the filters by words. */
    private record Hit(Row row, float relevance, int distance, List<String> found) {
    }

    private final BookStore store;
    private final ReviewStore reviews;
    private final AuthorStore authors;
    private final Supplier<Instant> clock;
    private volatile Snapshot snapshot;

    public Library(BookStore store, ReviewStore reviews, AuthorStore authors, Supplier<Instant> clock) {
        this.store = store;
        this.reviews = reviews;
        this.authors = authors;
        this.clock = clock;
    }

    /** One book, or 404: the same answer for a hidden book and for one that does not exist. */
    public Map<String, Object> get(Caller caller, String id) {
        return store.get(BookFields.id(id))
            .filter(b -> visible(caller, b))
            .map(b -> view(caller, b))
            .orElseThrow(() -> new Refusal(404, "no book with id " + id));
    }

    /**
     * One page of the reviews of the readers, counted from 1, with the totals of all pages. A book without reviews has
     * one empty page.
     */
    public Map<String, Object> reviews(Caller caller, String id, int page) {
        get(caller, id);
        if (page < 1) {
            throw new Refusal(400, "page must be 1 or more");
        }
        return reviews.page(id, page).orElseGet(() -> {
            if (page > 1) {
                throw new Refusal(404, "no page " + page + " of the reviews of book " + id);
            }
            return reviewPages(List.of()).getFirst();
        });
    }

    /**
     * Puts the given reviews in place of all that a book had; the order stays as given. A wrong entry is reported, the
     * others are saved.
     */
    public Map<String, Object> importReviews(Caller caller, List<?> input) {
        owner(caller);
        if (input.size() > MAX_IMPORT) {
            throw new Refusal(413, "at most " + MAX_IMPORT + " books at once, got " + input.size());
        }
        Set<String> books = snapshot().rows().stream().map(r -> text(r.stored(), "id")).collect(Collectors.toSet());
        List<Map<String, Object>> rejected = new ArrayList<>();
        Map<String, List<Map<String, Object>>> pages = new LinkedHashMap<>();
        for (int i = 0; i < input.size(); i++) {
            try {
                if (!(input.get(i) instanceof Map<?, ?> m) || !m.keySet().equals(Set.of("id", "reviews"))
                    || !(m.get("reviews") instanceof List<?> given)) {
                    throw new Refusal(400, "an entry must be {\"id\", \"reviews\"}");
                }
                String id = BookFields.id(m.get("id") instanceof String s ? s : null);
                if (!books.contains(id)) {
                    throw new Refusal(404, "no book with id " + id);
                }
                if (pages.putIfAbsent(id, reviewPages(given.stream().map(BookFields::review).toList())) != null) {
                    throw new Refusal(400, "id " + id + " is twice in the list");
                }
            } catch (Refusal r) {
                Map<String, Object> problem = new LinkedHashMap<>();
                problem.put("index", i);
                problem.put("id", input.get(i) instanceof Map<?, ?> m && m.get("id") instanceof String s ? s : null);
                problem.put("error", r.getMessage());
                rejected.add(problem);
            }
        }
        atOnce(pages.entrySet().stream().map(e -> (Runnable) () -> reviews.replace(e.getKey(), e.getValue())).toList());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", pages.size());
        out.put("rejected", rejected);
        return out;
    }

    /** The reviews of one book, page by page. Every page has the totals, so that one read is enough to show it. */
    private static List<Map<String, Object>> reviewPages(List<Map<String, Object>> all) {
        Map<String, Integer> stars = new LinkedHashMap<>();
        for (long n = 5; n > 0; n--) {
            long s = n;
            stars.put(Long.toString(n), (int) all.stream().filter(r -> Long.valueOf(s).equals(r.get("stars"))).count());
        }
        List<Map<String, Object>> pages = new ArrayList<>();
        int count = Math.max(1, (all.size() + REVIEWS - 1) / REVIEWS);
        for (int i = 0; i < count; i++) {
            Map<String, Object> page = new LinkedHashMap<>();
            page.put("total", all.size());
            page.put("stars", stars);
            page.put("page", i + 1);
            page.put("pages", count);
            page.put("reviews", all.subList(i * REVIEWS, Math.min(all.size(), (i + 1) * REVIEWS)));
            pages.add(page);
        }
        return pages;
    }

    /** All authors with a book that the caller may see: id, names, and the number of these books. */
    public Map<String, Object> authors(Caller caller) {
        Snapshot s = snapshot();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> a : s.authors()) {
            int books = booksOf(caller, s, a).size();
            if (books > 0) {
                Map<String, Object> short_ = new LinkedHashMap<>();
                List.of("id", "name", "names").forEach(f -> short_.put(f, a.get(f)));
                short_.put("books", books);
                out.add(short_);
            }
        }
        out.sort(Comparator.comparing(a -> text(a, "name")));
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("total", out.size());
        all.put("authors", out);
        return all;
    }

    /** One author, or 404; an author of only hidden books does not exist for a visitor. */
    public Map<String, Object> author(Caller caller, String id) {
        BookFields.id(id);
        Snapshot s = snapshot();
        return s.authors().stream().filter(a -> id.equals(a.get("id"))).findFirst()
            .map(a -> authorView(a, booksOf(caller, s, a).size()))
            .filter(a -> caller == Caller.OWNER || !a.get("books").equals(0))
            .orElseThrow(() -> new Refusal(404, "no author with id " + id));
    }

    /** The books of an author that the caller may see, the newest work first. */
    public List<Map<String, Object>> booksOf(Caller caller, String id) {
        Snapshot s = snapshot();
        return s.authors().stream().filter(a -> id.equals(a.get("id"))).findFirst().stream()
            .flatMap(a -> booksOf(caller, s, a).stream())
            .sorted(Comparator.comparing(Row::written, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(r -> text(r.stored(), "id")))
            .map(r -> listed(caller, r)).toList();
    }

    /** What is known about the authors of a book, in their order on it; one with two names comes once. */
    public List<Map<String, Object>> authorsOf(Caller caller, Map<String, Object> book) {
        Snapshot s = snapshot();
        return texts(book, "authors").stream()
            .flatMap(name -> s.authors().stream().filter(a -> texts(a, "names").contains(name)))
            .distinct().map(a -> authorView(a, booksOf(caller, s, a).size())).toList();
    }

    private static List<Row> booksOf(Caller caller, Snapshot s, Map<String, Object> author) {
        Set<String> names = Set.copyOf(texts(author, "names"));
        return s.rows().stream().filter(r -> caller == Caller.OWNER || r.isPublic())
            .filter(r -> texts(r.stored(), "authors").stream().anyMatch(names::contains)).toList();
    }

    private static Map<String, Object> authorView(Map<String, Object> author, int books) {
        Map<String, Object> out = new LinkedHashMap<>();
        AuthorFields.TYPES.keySet().forEach(f -> out.put(f, author.get(f)));
        out.put("books", books);
        return out;
    }

    /** Puts each given author in place of what was known about them. A wrong one is reported, the others are saved. */
    public Map<String, Object> importAuthors(Caller caller, List<?> input) {
        owner(caller);
        if (input.size() > MAX_IMPORT) {
            throw new Refusal(413, "at most " + MAX_IMPORT + " authors at once, got " + input.size());
        }
        // A name on a book must lead to one author only.
        Map<String, Object> taken = new HashMap<>();
        authors.all().forEach(a -> texts(a, "names").forEach(n -> taken.put(n, a.get("id"))));
        List<Map<String, Object>> rejected = new ArrayList<>();
        Map<Object, Map<String, Object>> good = new LinkedHashMap<>();
        for (int i = 0; i < input.size(); i++) {
            try {
                Map<String, Object> author = AuthorFields.check(input.get(i));
                Object id = author.get("id");
                if (good.containsKey(id)) {
                    throw new Refusal(400, "id " + id + " is twice in the list");
                }
                for (String name : texts(author, "names")) {
                    if (!id.equals(taken.getOrDefault(name, id))) {
                        throw new Refusal(409, "the name " + name + " belongs to the author " + taken.get(name));
                    }
                }
                taken.values().removeIf(id::equals);
                texts(author, "names").forEach(n -> taken.put(n, id));
                good.put(id, author);
            } catch (Refusal r) {
                Map<String, Object> problem = new LinkedHashMap<>();
                problem.put("index", i);
                problem.put("id", input.get(i) instanceof Map<?, ?> m && m.get("id") instanceof String s ? s : null);
                problem.put("error", r.getMessage());
                rejected.add(problem);
            }
        }
        try {
            atOnce(good.values().stream().map(a -> (Runnable) () -> authors.replace(a)).toList());
        } finally {
            changed();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", good.size());
        out.put("rejected", rejected);
        return out;
    }

    /** Forgets what is known about an author; the books stay. */
    public void deleteAuthor(Caller caller, String id) {
        owner(caller);
        if (!authors.delete(BookFields.id(id))) {
            throw new Refusal(404, "no author with id " + id);
        }
        changed();
    }

    /** Books by filters, in the order that {@link #SORTS} describes. */
    public Page list(Caller caller, Filter f, int offset, int limit) {
        if (limit < 1 || limit > MAX_LIMIT || offset < 0) {
            throw new Refusal(400, "limit must be from 1 to " + MAX_LIMIT + " and offset 0 or more");
        }
        oneOf("status", f.status(), BookFields.STATUSES);
        oneOf("format", f.format(), BookFields.FORMATS);
        oneOf("sort", f.sort(), SORTS);
        if (caller != Caller.OWNER && (f.year() != null || f.status() != null)) {
            throw new Refusal(401, "purchases and reading progress are shown only to the owner");
        }
        Snapshot s = snapshot();
        List<Hit> hits = f.q() == null ? hits(caller, f, s, null) : List.of();
        Match match = Match.EXACT;
        if (f.q() != null) {
            // Typos are forgiven only when nothing that this caller may see matches as written.
            ContextIndex.Query q = s.index().query(f.q());
            hits = hits(caller, f, s, q.search(false));
            if (hits.isEmpty() && q.isLong()) {
                ContextIndex.Closest closest = q.closest(i -> distance(caller, f, s.rows().get(i)) != TextMatch.NONE);
                hits = hits(caller, f, s, closest.result());
                match = hits.isEmpty() ? Match.EXACT : !closest.all() ? Match.PARTIAL : closest.typos() ? Match.SIMILAR : Match.EXACT;
            } else if (hits.isEmpty()) {
                hits = hits(caller, f, s, q.search(true));
                match = hits.isEmpty() ? Match.EXACT : Match.SIMILAR;
            }
        }
        // The same for the filters by words.
        if (hits.stream().anyMatch(h -> h.distance() < TextMatch.SIMILAR)) {
            hits = hits.stream().filter(h -> h.distance() < TextMatch.SIMILAR).toList();
        } else if (!hits.isEmpty()) {
            match = match == Match.PARTIAL ? match : Match.SIMILAR;
        }
        List<Hit> sorted = hits.stream().sorted(order(f)).toList();
        List<Hit> page = sorted.stream().skip(offset).limit(limit).toList();
        Map<String, List<String>> found = new LinkedHashMap<>();
        page.stream().filter(h -> !h.found().isEmpty()).forEach(h -> found.put(text(h.row().stored(), "id"), h.found()));
        return new Page(sorted.size(), offset, limit, match, page.stream().map(h -> listed(caller, h.row())).toList(), found);
    }

    private static List<Hit> hits(Caller caller, Filter f, Snapshot s, ContextIndex.Result context) {
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < s.rows().size(); i++) {
            Row r = s.rows().get(i);
            int distance = context != null && context.scores()[i] == 0 ? TextMatch.NONE : distance(caller, f, r);
            if (distance != TextMatch.NONE) {
                hits.add(new Hit(r, context == null ? 0 : context.scores()[i], distance,
                    context == null ? List.of() : context.found(i)));
            }
        }
        return hits;
    }

    /** How far a book is from all filters but {@code q}, or {@link TextMatch#NONE}: also for one that the caller may not see. */
    private static int distance(Caller caller, Filter f, Row r) {
        return caller != Caller.OWNER && !r.isPublic()
                || f.status() != null && !f.status().equals(r.view().get("status"))
                || f.format() != null && !f.format().equals(r.view().get("format"))
                || f.language() != null && !f.language().equalsIgnoreCase(text(r.stored(), "language"))
                || f.year() != null && !f.year().equals(r.bought())
                || f.myReview() != null && f.myReview() != (r.stored().get("my_review") != null)
                || !f.written().overlaps(r.written(), r.written())
                || !f.published().overlaps(r.published(), r.published())
                || !describes(r.stored(), f.epoch()) ? TextMatch.NONE : distance(f, r);
    }

    private static Comparator<Hit> order(Filter f) {
        // Visitors get this order too, but never the dates behind it (OWNER_ONLY).
        Comparator<Hit> newest = Comparator.comparing(h -> h.row().stored(), NEWEST);
        Comparator<Hit> rating = Comparator.comparingDouble(h -> -h.row().rating());
        Comparator<Hit> reviewed = Comparator.comparing((Hit h) -> h.row().stored().get("my_review") == null)
            .thenComparing(h -> text(h.row().stored(), "my_reviewed_at"), Comparator.reverseOrder());
        Comparator<Hit> order = switch (f.sort() == null ? "" : f.sort()) {
            case "rating" -> rating;
            case "bought" -> newest;
            case "written" -> Comparator.comparing(h -> h.row().written(), Comparator.nullsLast(Comparator.reverseOrder()));
            case "published" -> Comparator.comparing(h -> h.row().published(), Comparator.nullsLast(Comparator.reverseOrder()));
            case "title" -> Comparator.comparing(h -> String.join(" ", h.row().titles().getFirst()));
            case "reviewed" -> reviewed;
            default -> f.q() == null ? Boolean.TRUE.equals(f.myReview()) ? Comparator.comparingInt(Hit::distance).thenComparing(reviewed)
                : Comparator.comparingInt(Hit::distance) : Comparator.comparingDouble((Hit h) -> -h.relevance()).thenComparingInt(Hit::distance);
        };
        return order.thenComparing(newest);
    }

    private static boolean describes(Map<String, Object> book, Range epoch) {
        return epoch.from() == null && epoch.to() == null || objects(book, "periods").stream()
            .anyMatch(p -> epoch.overlaps(((Long) p.get("from")).intValue(), ((Long) p.get("to")).intValue()));
    }

    /** What a browser needs to complete titles, names, places and events by itself: small, and the same until a book changes. */
    public Suggestions suggestions(Caller caller) {
        Snapshot s = snapshot();
        List<List<Object>> books = new ArrayList<>();
        Map<String, Integer> authors = new HashMap<>();
        Map<String, Integer> series = new HashMap<>();
        Map<String, Integer> places = new HashMap<>();
        Map<String, Integer> events = new HashMap<>();
        Map<String, Integer> people = new HashMap<>();
        for (Row r : s.rows()) {
            if (caller != Caller.OWNER && !r.isPublic()) {
                continue;
            }
            List<String> by = texts(r.stored(), "authors");
            books.add(Arrays.asList(r.stored().get("id"), r.stored().get("title"), by.isEmpty() ? "" : by.getFirst()));
            by.forEach(a -> authors.merge(a, 1, Integer::sum));
            texts(r.stored(), "series").forEach(a -> series.merge(a, 1, Integer::sum));
            objects(r.stored(), "places").forEach(p -> places.merge(texts(p, "names").getFirst(), 1, Integer::sum));
            objects(r.stored(), "events").forEach(e -> events.merge(texts(e, "names").getFirst(), 1, Integer::sum));
            objects(r.stored(), "people").forEach(p -> people.merge(text(p, "name"), 1, Integer::sum));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("books", books);
        out.put("authors", authors);
        out.put("series", series);
        out.put("places", places);
        out.put("events", events);
        out.put("people", people);
        return new Suggestions(s.version() + (caller == Caller.OWNER ? "-owner" : "-public"), out);
    }

    /** Reads the books before the first request needs them. */
    public void warmUp() {
        snapshot();
    }

    /** Totals of all books, or of those bought in one year; purchases and reading are counted only for the owner. */
    public Map<String, Object> stats(Caller caller, Integer year) {
        if (caller != Caller.OWNER && year != null) {
            throw new Refusal(401, "purchases are shown only to the owner");
        }
        List<Map<String, Object>> books = snapshot().rows().stream()
            .filter(r -> caller == Caller.OWNER || r.isPublic())
            .map(Row::view)
            .filter(b -> year == null || year.equals(purchaseYear(b)))
            .toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("year", year);
        out.put("total", books.size());
        if (caller == Caller.OWNER) {
            out.put("by_status", count(books, b -> List.of(b.get("status"))));
            out.put("by_purchase_year", count(books, b ->
                List.of(purchaseYear(b) == null ? "unknown" : purchaseYear(b).toString())));
        }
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
        changed();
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
        changed();
        return view(caller, book);
    }

    public void delete(Caller caller, String id) {
        owner(caller);
        if (!store.delete(BookFields.id(id))) {
            throw new Refusal(404, "no book with id " + id);
        }
        reviews.replace(id, List.of());
        changed();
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
        try {
            atOnce(books.stream().map(b -> (Runnable) () -> store.merge(b)).toList());
        } finally {
            changed();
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

    /** Saves many things at the same time; the first failure is thrown after all have ended. */
    private static void atOnce(List<Runnable> saves) {
        try (ExecutorService pool = Executors.newFixedThreadPool(IMPORT_THREADS, Thread.ofVirtual().factory())) {
            List<Future<?>> running = new ArrayList<>();
            saves.forEach(s -> running.add(pool.submit(s)));
            for (Future<?> save : running) {
                save.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("import interrupted", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Refusal r) {
                throw r;
            }
            throw new IllegalStateException("saving failed", e.getCause());
        }
    }

    private void changed() {
        store.changed();
        snapshot = null;
    }

    private Snapshot snapshot() {
        Snapshot s = snapshot;
        Instant now = clock.get();
        if (s == null || !now.isBefore(s.until())) {
            // The version is read before the books: a change in between only makes the next check read them again.
            String version = store.version();
            s = s != null && s.version().equals(version) && now.isBefore(s.readAt().plus(FULL_CACHE))
                ? s.until(now.plus(CACHE)) : read(version, now);
            snapshot = s;
        }
        return s;
    }

    private Snapshot read(String version, Instant now) {
        List<Map<String, Object>> books = store.all();
        double average = books.stream().filter(b -> b.get("rating_avg") != null).mapToDouble(b -> decimal(b, "rating_avg"))
            .average().orElse(0);
        List<Row> rows = new ArrayList<>(books.size());
        ContextIndex.Builder index = new ContextIndex.Builder();
        for (Map<String, Object> b : books) {
            double readers = decimal(b, "rating_count");
            rows.add(new Row(b, view(Caller.OWNER, b), Boolean.TRUE.equals(b.get("is_public")),
                b.get("rating_avg") == null ? 0
                    : (decimal(b, "rating_avg") * readers + average * DOUBTING_READERS) / (readers + DOUBTING_READERS),
                year(b, "purchased_at"), year(b, "date_written_at"), year(b, "publication_date"),
                words(List.of(text(b, "title"), text(b, "title_alt"))), words(texts(b, "authors")),
                words(texts(b, "series")), words(texts(b, "genres")), words(names(b, "places")), words(names(b, "events"))));
            describe(b, index.book());
        }
        return new Snapshot(version, now, now.plus(CACHE), rows, index.build(), authors.all());
    }

    /** Everything that can be searched for in one book. */
    private static void describe(Map<String, Object> b, ContextIndex.Builder index) {
        index.text(ContextIndex.Field.TITLE, text(b, "title")).text(ContextIndex.Field.TITLE, text(b, "title_alt"));
        texts(b, "authors").forEach(t -> index.text(ContextIndex.Field.AUTHOR, t));
        texts(b, "series").forEach(t -> index.text(ContextIndex.Field.SERIES, t));
        texts(b, "genres").forEach(t -> index.text(ContextIndex.Field.GENRE, t));
        for (Map<String, Object> p : objects(b, "places")) {
            boolean main = "main".equals(p.get("role"));
            texts(p, "names").forEach(t -> index.text(main ? ContextIndex.Field.PLACE : ContextIndex.Field.MINOR_PLACE, t));
            texts(p, "within").forEach(t -> index.text(ContextIndex.Field.AREA, t));
            if (NATURE.containsKey(text(p, "kind"))) {
                texts(p, "names").forEach(index::nature);
                index.text(ContextIndex.Field.AREA, "mentioned".equals(p.get("role")) ? null : NATURE.get(text(p, "kind")));
            }
        }
        for (Map<String, Object> e : objects(b, "events")) {
            boolean main = "main".equals(e.get("role"));
            texts(e, "names").forEach(t -> index.text(main ? ContextIndex.Field.EVENT : ContextIndex.Field.MINOR_EVENT, t));
            // A book about Stalingrad is a book about the Second World War, but one about the whole war comes first.
            texts(e, "within").forEach(t -> index.text(main ? ContextIndex.Field.LARGER_EVENT : ContextIndex.Field.MINOR_EVENT, t));
        }
        for (Map<String, Object> p : objects(b, "people")) {
            index.text("main".equals(p.get("role")) ? ContextIndex.Field.PERSON : ContextIndex.Field.MINOR_PERSON, text(p, "name"));
        }
        for (Map<String, Object> k : objects(b, "keywords")) {
            index.text(ContextIndex.Field.KEYWORD, text(k, "text")).text(ContextIndex.Field.KEYWORD, text(k, "en"));
            if (k.get("from") instanceof Long from && k.get("to") instanceof Long to) {
                index.years(ContextIndex.Field.EVENT_PERIOD, from.intValue(), to.intValue());
            }
        }
        for (Map<String, Object> p : objects(b, "periods")) {
            index.years(ContextIndex.Field.PERIOD, ((Long) p.get("from")).intValue(), ((Long) p.get("to")).intValue());
        }
        texts(b, "reader_words").forEach(t -> index.text(ContextIndex.Field.READERS, t));
        index.text(ContextIndex.Field.GIST, text(b, "gist"))
            .text(ContextIndex.Field.REVIEW, text(b, "review_ru")).text(ContextIndex.Field.REVIEW, text(b, "review_en"))
            .text(ContextIndex.Field.DESCRIPTION, text(b, "description"));
    }

    /** The names of the places or events of a book, with the larger ones around them. */
    private static List<String> names(Map<String, Object> book, String field) {
        List<String> names = new ArrayList<>();
        objects(book, field).forEach(p -> {
            names.addAll(texts(p, "names"));
            names.addAll(texts(p, "within"));
        });
        return names;
    }

    private static boolean visible(Caller caller, Map<String, Object> book) {
        return caller == Caller.OWNER || Boolean.TRUE.equals(book.get("is_public"));
    }

    /** Whether a visitor may not see a field. The owner's reviews are for everybody, and their stars belong to them. */
    private static boolean hidden(Map<String, Object> book, String field) {
        return OWNER_ONLY.contains(field) && !(field.equals("my_rating") && book.get("my_review") != null);
    }

    /** Whether the owner recommends the book to the readers of the closed shelf; a new book is recommended until they say no. */
    static boolean recommended(Map<String, Object> book) {
        return !Boolean.FALSE.equals(book.get("recommended"));
    }

    /** A book as the caller sees it: every field in one order, an unknown one as null, status and format filled in. */
    private static Map<String, Object> view(Caller caller, Map<String, Object> book) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String field : BookFields.TYPES.keySet()) {
            if (caller == Caller.OWNER || !hidden(book, field)) {
                out.put(field, book.get(field));
            }
        }
        // art_type 1 is an audiobook at litres; the other types are texts.
        out.computeIfAbsent("format", k -> Objects.equals(book.get("art_type"), 1L) ? "audiobook" : "ebook");
        out.computeIfAbsent("source", k -> book.get("litres_id") == null ? null : "litres");
        if (caller == Caller.OWNER) {
            out.computeIfAbsent("status", k -> status(book));
            out.put("recommended", recommended(book));
            out.put("is_public", Boolean.TRUE.equals(book.get("is_public")));
        }
        return out;
    }

    /** A book in a list: without the long fields. */
    private static Map<String, Object> listed(Caller caller, Row r) {
        Map<String, Object> out = new LinkedHashMap<>(r.view());
        out.keySet().removeIf(k -> DETAILS.contains(k) || caller != Caller.OWNER && hidden(r.stored(), k));
        return out;
    }

    /** What the owner recorded wins; otherwise the reading progress of litres tells it. */
    private static String status(Map<String, Object> book) {
        if (Boolean.TRUE.equals(book.get("is_finished"))) {
            return "finished";
        }
        return book.get("read_percent") instanceof Long p && p > 0 ? "reading" : "unread";
    }

    /** How far the book is from the filters by words, or {@link TextMatch#NONE}. */
    private static int distance(Filter f, Row r) {
        int distance = 0;
        distance = add(distance, f.title(), r.titles());
        distance = add(distance, f.author(), r.authors());
        distance = add(distance, f.genre(), r.genres());
        distance = add(distance, f.series(), r.series());
        distance = add(distance, f.place(), r.places());
        return add(distance, f.event(), r.events());
    }

    private static int add(int distance, String query, List<List<String>> texts) {
        if (query == null || distance == TextMatch.NONE) {
            return distance;
        }
        List<String> words = TextMatch.words(query);
        if (words.isEmpty()) {
            throw new Refusal(400, "nothing to search for in: " + query);
        }
        int best = texts.stream().mapToInt(t -> TextMatch.score(words, t))
            .filter(s -> s != TextMatch.NONE).min().orElse(TextMatch.NONE);
        return best == TextMatch.NONE ? best : distance + best;
    }

    private static void oneOf(String name, String value, Set<String> allowed) {
        if (value != null && !allowed.contains(value)) {
            throw new Refusal(400, name + " must be one of " + allowed.stream().sorted().toList());
        }
    }

    private static List<List<String>> words(List<String> texts) {
        return texts.stream().map(TextMatch::words).toList();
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
        return year(book, "purchased_at");
    }

    private static Integer year(Map<String, Object> book, String field) {
        return book.get(field) instanceof String s ? Integer.valueOf(yearOf(s)) : null;
    }

    /** The year of a date: 1998 of 1998-01-01, and -50 (50 BCE) of -0050-01-01. */
    static int yearOf(String date) {
        return Integer.parseInt(date.substring(0, date.indexOf('-', 1)));
    }

    private static double decimal(Map<String, Object> book, String field) {
        return book.get(field) instanceof Number n ? n.doubleValue() : 0;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objects(Map<String, Object> book, String field) {
        return book.get(field) instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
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
