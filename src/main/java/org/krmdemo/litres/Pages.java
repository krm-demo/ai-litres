package org.krmdemo.litres;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.krmdemo.thtool.ThymeleafTool;

/** The HTML pages: th-tool templates from {@code resources/pages}. {@code th:text} escapes every value of a book. */
final class Pages {

    /** The visit counter that krm-demo.org and its subdomains share: https://github.com/krm-demo/ai-sites-visits. */
    static final String VISITS = "https://visits.krm-demo.org";

    /** Reviews by one reader in one day, from which on the page puts them last; scripts/reader-reviews.py sorts so. */
    private static final int HASTY = 5;
    private static final int LONG_REVIEW = 600;

    private static final Set<String> NATURE = Set.of("river", "mountains", "sea", "lake", "ocean");

    private static final String SITE_SCRIPT = resource("build.js") + resource("site.js");

    /** The fields of the search form. */
    private static final List<String> FIELDS = List.of("q", "title", "author", "genre", "series", "place", "event", "year", "status",
        "format", "written_from", "written_to", "published_from", "published_to", "epoch_from", "epoch_to", "sort");

    private final String list = template("list");
    private final String book = template("book");
    private final String author = template("author");
    private final String stats = template("stats");
    private final String error = template("error");
    private final String login = template("login");
    private final String loginScript = resource("login.js");
    private final String docs = template("docs");
    private final String docsScript = resource("docs.js");
    private final String listScript = resource("list.js");
    private final String icon = resource("icon.svg");
    private final String openapi = resource("/openapi.yaml");

    String list(Caller caller, Map<String, String> query, Library.Page page) {
        Map<String, Object> vars = new LinkedHashMap<>();
        Map<String, String> q = new LinkedHashMap<>();
        for (String name : FIELDS) {
            q.put(name, query.getOrDefault(name, ""));
        }
        vars.put("query", q);
        vars.put("asked", FIELDS.stream().anyMatch(f -> !f.equals("sort") && query.containsKey(f)));
        vars.put("heading", switch (query.getOrDefault("sort", "")) {
            case "rating" -> "Best rated books";
            case "written" -> "Newest written books";
            case "published" -> "Newest published books";
            case "title" -> "Books by title";
            default -> "Newest in my library";
        });
        vars.put("filtered", FIELDS.stream().anyMatch(f -> !f.equals("sort") && !f.equals("q") && query.containsKey(f)));
        vars.put("books", page.books());
        vars.put("found", page.found());
        vars.put("total", page.total());
        vars.put("match", page.match().name());
        vars.put("from", page.offset() + 1);
        vars.put("to", page.offset() + page.books().size());
        vars.put("previous", page.offset() == 0 ? null : link(query, Math.max(0, page.offset() - page.limit())));
        vars.put("next", page.offset() + page.books().size() >= page.total() ? null
            : link(query, page.offset() + page.limit()));
        return render(list, caller, vars).replace("/*SCRIPT*/", listScript);
    }

    /**
     * {@code lang} is the language of the reader, {@code en} or {@code ru}: the review in it is shown first.
     * {@code authors} is what is known about its authors, {@code readers} is one page of the reviews of the readers, {@code open} shows it unfolded.
     */
    String book(Caller caller, Map<String, Object> fields, List<Map<String, Object>> authors, Map<String, Object> readers, boolean open, String lang) {
        boolean ru = fields.get("review_ru") != null;
        boolean en = fields.get("review_en") != null;
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("b", fields);
        vars.put("authors", authors);
        vars.put("lang", lang);
        vars.put("readers", readers);
        vars.put("open", open);
        long page = ((Number) readers.get("page")).longValue();
        vars.put("previous", page == 1 ? null : "/books/" + fields.get("id") + "?reviews=" + (page - 1) + "#reviews");
        vars.put("next", page == ((Number) readers.get("pages")).longValue() ? null
            : "/books/" + fields.get("id") + "?reviews=" + (page + 1) + "#reviews");
        vars.put("review", ru && en ? lang : ru ? "ru" : en ? "en" : null);
        return render(book, caller, vars);
    }

    /** An author with their books in this library. */
    String author(Caller caller, Map<String, Object> fields, List<Map<String, Object>> books, String lang) {
        return render(author, caller, Map.of("a", fields, "books", books, "lang", lang));
    }

    /** {@code calls} of the Lambda today and in the last 7, 30 and 92 days, or {@code null} when nobody knows. */
    String stats(Caller caller, Map<String, Object> numbers, List<Long> calls) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("s", numbers);
        vars.put("calls", calls);
        return render(stats, caller, vars);
    }

    String error(int status, String message) {
        return render(error, Caller.ANONYMOUS, Map.of("status", status, "message", message));
    }

    String login() {
        return render(login, Caller.ANONYMOUS, Map.of()).replace("/*SCRIPT*/", loginScript);
    }

    /** The page to read and try the API: Scalar over {@link #openapi()}. */
    String docs(Caller caller) {
        return render(docs, caller, Map.of()).replace("/*SCRIPT*/", docsScript);
    }

    /** The OpenAPI description of the REST API. */
    String openapi() {
        return openapi;
    }

    /** The script of the sign-in page as a source for the Content-Security-Policy: this script and no other. */
    String loginScriptSource() {
        return source(loginScript);
    }

    /** The scripts that every page has: its own one and the visit counter of krm-demo.org. */
    String siteScriptSources() {
        return source(SITE_SCRIPT) + " " + VISITS + "/visits.js";
    }

    String listScriptSource() {
        return source(listScript);
    }

    /** The icon of the site: a book inside [( and )]. */
    String icon() {
        return icon;
    }

    /** Years as people write them: 1941, 1941–1945, 44 BCE. */
    private static String years(Map<String, Object> period) {
        long from = ((Number) period.get("from")).longValue();
        long to = ((Number) period.get("to")).longValue();
        String sign = Boolean.TRUE.equals(period.get("approximate")) ? "≈ " : "";
        if (from == to) {
            return sign + year(from);
        }
        return sign + (from < 0 && to < 0 ? -from + "–" + year(to) : from < 0 ? year(from) + " – " + to : from + "–" + to);
    }

    private static String year(long y) {
        return y < 0 ? -y + " BCE" : Long.toString(y);
    }

    private static String rating(Map<String, Object> book) {
        return String.format(Locale.ROOT, "%.2f", ((Number) book.get("rating_avg")).doubleValue());
    }

    /** How much of the five stars a rating fills. */
    private static String percent(Object rating) {
        return String.format(Locale.ROOT, "%.1f", ((Number) rating).doubleValue() * 20);
    }

    /** "1 отзыв", "3 отзыва", "12 отзывов". */
    private static String reviews(Object number) {
        long n = ((Number) number).longValue();
        long tens = n % 100;
        String word = n % 10 == 1 && tens != 11 ? "отзыв" : n % 10 >= 2 && n % 10 <= 4 && (tens < 12 || tens > 14) ? "отзыва" : "отзывов";
        return String.format(Locale.ROOT, "%,d", n).replace(',', '\u00a0') + " " + word;
    }

    private static String count(Object number) {
        return String.format(Locale.ROOT, "%,d", ((Number) number).longValue());
    }

    String docsScriptSource() {
        return source(docsScript);
    }

    static String source(String script) {
        return "'sha256-" + Base64.getEncoder().encodeToString(OwnerKey.hash(script)) + "'";
    }

    /** Functions for the templates. */
    static final class Format {

        public String years(Map<String, Object> period) {
            return Pages.years(period);
        }

        /** The year of a date. */
        public String year(String date) {
            return Pages.year(Library.yearOf(date));
        }

        /** A date as it is stored, or only the year before our era. */
        public String date(String date) {
            return date.startsWith("-") ? year(date) : date;
        }

        public String rating(Map<String, Object> book) {
            return Pages.rating(book);
        }

        public String percent(Object rating) {
            return Pages.percent(rating);
        }

        public String reviews(Object number) {
            return Pages.reviews(number);
        }

        /** Whether a reader wrote so many reviews in one day that they hardly read all those books. */
        public boolean hasty(Map<String, Object> review) {
            return review.get("per_day") instanceof Number n && n.intValue() >= HASTY;
        }

        /** The beginning of a long review, or {@code null} for one that is short enough to show at once. */
        public String beginning(String text) {
            return text.length() <= LONG_REVIEW ? null : text.substring(0, text.lastIndexOf(' ', LONG_REVIEW) > 0
                ? text.lastIndexOf(' ', LONG_REVIEW) : LONG_REVIEW) + "…";
        }

        /** The id of the known author with this name, or {@code null}. */
        public Object known(List<Map<String, Object>> authors, String name) {
            return authors.stream().filter(a -> ((List<?>) a.get("names")).contains(name)).map(a -> a.get("id")).findFirst().orElse(null);
        }

        /** 1947, 1947–2020, 100–44 BCE; {@code null} when the year of birth is unknown. */
        public String life(Map<String, Object> author) {
            if (!(author.get("born") instanceof Number born)) {
                return null;
            }
            return author.get("died") == null ? Pages.year(born.longValue())
                : Pages.years(Map.of("from", born, "to", author.get("died")));
        }

        /** The text about an author in this language, else in the other one; {@code null} when there is none. */
        public String about(Map<String, Object> author, String lang) {
            Object text = author.get("about_" + lang);
            return (String) (text != null ? text : author.get(lang.equals("ru") ? "about_en" : "about_ru"));
        }

        /** The article in Wikipedia in this language, else in the other one; {@code null} when there is none. */
        public String wikipedia(Map<String, Object> author, String lang) {
            Object link = author.get("wikipedia_" + lang);
            return (String) (link != null ? link : author.get(lang.equals("ru") ? "wikipedia_en" : "wikipedia_ru"));
        }

        /** The places of some kinds that tell something about a book, such as its rivers; the kinds are separated by spaces. */
        public List<Map<?, ?>> ofKind(List<?> places, String kinds) {
            return places == null ? List.of() : places.stream().<Map<?, ?>>map(p -> (Map<?, ?>) p)
                .filter(p -> !"mentioned".equals(p.get("role")) && List.of(kinds.split(" ")).contains(String.valueOf(p.get("kind"))))
                .toList();
        }

        /** Without those that a book only mentions: they are for the search. */
        public List<Map<?, ?>> shown(List<?> events) {
            return events == null ? List.of() : events.stream().<Map<?, ?>>map(e -> (Map<?, ?>) e)
                .filter(e -> !"mentioned".equals(e.get("role"))).toList();
        }

        /** Whether a place stands among the labels of a book: a river that only flows by is in the table below. */
        public boolean label(Map<String, Object> place) {
            return "main".equals(place.get("role")) || !"mentioned".equals(place.get("role")) && !NATURE.contains(String.valueOf(place.get("kind")));
        }

        /** The share of the longest bar. */
        public String bar(Map<String, Object> stars, Object number) {
            double most = stars.values().stream().mapToDouble(n -> ((Number) n).doubleValue()).max().orElse(1);
            return String.format(Locale.ROOT, "%.1f", ((Number) number).doubleValue() * 100 / Math.max(1, most));
        }

        /** The smallest file of a picture that is at least so wide, else the widest one. */
        public String picture(Map<String, Object> picture, int width) {
            List<Long> widths = widths(picture);
            return file(picture, widths.stream().filter(w -> w >= width).findFirst().orElse(widths.getLast()));
        }

        /** All files of a picture for {@code srcset}: the browser takes the one that fits its screen. */
        public String pictures(Map<String, Object> picture) {
            return widths(picture).stream().map(w -> file(picture, w) + " " + w + "w").collect(Collectors.joining(", "));
        }

        private static List<Long> widths(Map<String, Object> picture) {
            return ((List<?>) picture.get("widths")).stream().map(w -> ((Number) w).longValue()).sorted().toList();
        }

        private static String file(Map<String, Object> picture, long width) {
            return picture.get("path") + "-" + width + ".webp";
        }

        public String count(Object number) {
            return Pages.count(number);
        }
    }

    static final Format FORMAT = new Format();

    static String render(String template, Caller caller, Map<String, Object> vars) {
        // A tool holds the variables of one page, so every page gets its own.
        return new ThymeleafTool(ctx -> {
            ctx.setVariable("owner", caller == Caller.OWNER);
            ctx.setVariable("fmt", FORMAT);
            vars.forEach(ctx::setVariable);
        }).processTemplateContent(template).replace("/*SITE*/", SITE_SCRIPT);
    }

    private static String link(Map<String, String> query, int offset) {
        Map<String, String> q = new TreeMap<>(query);
        q.put("offset", Integer.toString(offset));
        StringBuilder out = new StringBuilder("/");
        q.forEach((k, v) -> out.append(out.length() == 1 ? '?' : '&').append(k).append('=')
            .append(URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return out.toString();
    }

    private static String template(String name) {
        // The page /docs takes only the frame: the rest would restyle the buttons and fields of Scalar.
        return resource(name + ".html").replace("<!--HEADER-->", resource("header.html"))
            .replace("<!--FOOTER-->", resource("footer.html")).replace("<!--BUILD-->", build("Build #", "updated")).replace("<!--ABOUT-->", resource("about.html")).replace("<!--SITE-->", resource("site.html"))
            .replace("/*STYLE*/", "/*FRAME*/\n" + resource("style.css"))
            .replace("/*LIST*/", name.equals("list") ? resource("list.css") : "")
            .replace("/*FRAME*/", resource("head.css") + resource("frame.css"));
    }

    /** The line about the build that made this program, or nothing when it was made by hand. */
    static String build(String name, String updated) {
        return Pages.class.getResource("/build.json") == null ? "" : build(resource("/build.json"), name, updated);
    }

    /** @param json what the workflow Build writes: {@code number} and id of the {@code run}, and the time {@code at} in UTC */
    static String build(String json, String name, String updated) {
        try {
            Map<?, ?> b = LibraryApi.JSON.readValue(json, Map.class);
            String at = Instant.parse((String) b.get("at")).toString();
            return "<p class=\"build\"><a href=\"https://github.com/krm-demo/ai-litres/actions/runs/" + Long.parseLong((String) b.get("run"))
                + "\" target=\"_blank\" rel=\"noopener noreferrer\">" + name + Long.parseLong((String) b.get("number")) + "</a> · " + updated
                + " <time datetime=\"" + at + "\">" + at + "</time></p>";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String resource(String name) {
        String path = name.startsWith("/") ? name : "/pages/" + name;
        try (InputStream in = Pages.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
