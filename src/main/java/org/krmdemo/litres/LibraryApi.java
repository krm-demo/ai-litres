package org.krmdemo.litres;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * HTTP on top of the {@link Library}, independent of AWS Lambda: REST with JSON under {@code /api/v1}, HTML pages for
 * people everywhere else, and the {@link McpServer} for AI assistants. It only translates; every rule about books is in the library.
 */
public final class LibraryApi {

    /** An HTTP request; header names in lower case, {@code body} may be null. */
    public record Request(String method, String path, Map<String, String> headers, Map<String, String> query,
                          String body) {
    }

    /** An HTTP answer. */
    public record Response(int status, Map<String, String> headers, String body) {
    }

    private static final String API = "/api/v1";
    /** Scalar draws the page /docs; pages/docs.html also pins the hash of this file. */
    private static final String SCALAR = "https://cdn.jsdelivr.net/npm/@scalar/api-reference@1.89.0/dist/browser/standalone.js";
    private static final Set<String> FILTERS = Set.of("q", "title", "author", "genre", "series", "place", "event", "year", "status",
        "format", "language", "written_from", "written_to", "published_from", "published_to", "epoch_from", "epoch_to", "sort",
        "offset", "limit");

    private static final Pattern LANG = Pattern.compile("(?:^|;\\s*)lang=(en|ru)(?:;|$)");
    private static final Pattern SKIN = Pattern.compile("(?:^|;\\s*)skin=(light|dark|scientific|pulp)(?:;|$)");

    /** The longest text of a filter. */
    static final int MAX_WORDS = 200;

    static final ObjectMapper JSON = new ObjectMapper()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final Library library;
    private final OwnerKey ownerKey;
    private final LambdaCalls calls;
    private final Pages pages = new Pages();
    private final McpServer mcp;

    public LibraryApi(Library library, OwnerKey ownerKey, LambdaCalls calls) {
        this.library = library;
        this.ownerKey = ownerKey;
        this.calls = calls;
        this.mcp = new McpServer(library);
    }

    /** Answers one request; whatever goes wrong becomes an answer too. */
    public Response handle(Request r) {
        String path = r.path() == null || r.path().isEmpty() ? "/" : r.path();
        if (isMcp(path)) {
            return mcp.handle(r);
        }
        boolean api = path.equals("/api") || path.startsWith("/api/");
        try {
            Caller caller = ownerKey.caller(r.headers());
            return api ? rest(caller, r, path) : skinned(r, html(caller, r, path));
        } catch (Refusal e) {
            return skinned(r, failure(api, e.status(), e.getMessage()));
        } catch (RuntimeException e) {
            // Logged for CloudWatch; the caller learns nothing about the inside.
            System.err.println("ERROR " + r.method() + " " + path + ": " + e);
            e.printStackTrace();
            return failure(api, 500, "internal error");
        }
    }

    /** Whether a path belongs to the MCP server, which knows no owner. */
    static boolean isMcp(String path) {
        return path.equals(McpServer.PATH) || path.equals(McpServer.PATH + "/");
    }

    // ---------------------------------------------------------------------------------------------------------- REST

    private Response rest(Caller caller, Request r, String path) {
        String route = path.startsWith(API) ? path.substring(API.length()) : "?";
        String method = "HEAD".equals(r.method()) ? "GET" : r.method();
        Map<String, String> q = r.query();
        if (route.equals("/books")) {
            return switch (method) {
                case "GET" -> json(200, page(list(caller, q, FILTERS)));
                case "POST" -> {
                    Map<String, Object> book = library.create(caller, body(r, Map.class));
                    Response created = json(201, book);
                    created.headers().put("location", API + "/books/" + book.get("id"));
                    yield created;
                }
                default -> throw notAllowed(method, "GET, POST");
            };
        }
        if (route.equals("/books/search")) {
            only(method, "GET");
            if (blank(q.get("title")) && blank(q.get("author"))) {
                throw new Refusal(400, "search needs title or author (or both)");
            }
            return json(200, page(list(caller, q, Set.of("title", "author", "offset", "limit"))));
        }
        if (route.equals("/books/import")) {
            only(method, "POST");
            return json(200, library.importBooks(caller, body(r, List.class)));
        }
        if (route.equals("/stats")) {
            only(method, "GET");
            known(q, Set.of("year"));
            return json(200, library.stats(caller, number(q, "year")));
        }
        if (route.equals("/usage")) {
            only(method, "GET");
            known(q, Set.of());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("zone", LambdaCalls.ZONE.getId());
            Map<String, Long> days = new LinkedHashMap<>();
            calls.byDay().forEach((day, n) -> days.put(day.toString(), n));
            out.put("lambda_calls", days);
            return json(200, out);
        }
        if (route.equals("/suggestions")) {
            only(method, "GET");
            known(q, Set.of());
            Library.Suggestions found = library.suggestions(caller);
            // The browser keeps them and only asks whether they are still good.
            String tag = '"' + found.version() + '"';
            Response answer = tag.equals(r.headers().getOrDefault("if-none-match", "").replace("W/", ""))
                ? new Response(304, headers("application/json; charset=utf-8"), "") : json(200, found.content());
            answer.headers().put("etag", tag);
            answer.headers().put("cache-control", "private, no-cache");
            return answer;
        }
        if (route.equals("/reviews/import")) {
            only(method, "POST");
            return json(200, library.importReviews(caller, body(r, List.class)));
        }
        if (route.equals("/authors")) {
            only(method, "GET");
            known(q, Set.of());
            return json(200, library.authors(caller));
        }
        if (route.equals("/authors/import")) {
            only(method, "POST");
            return json(200, library.importAuthors(caller, body(r, List.class)));
        }
        if (route.startsWith("/authors/")) {
            String id = route.substring("/authors/".length());
            return switch (method) {
                case "GET" -> json(200, library.author(caller, id));
                case "DELETE" -> {
                    library.deleteAuthor(caller, id);
                    yield new Response(204, headers("application/json; charset=utf-8"), "");
                }
                default -> throw notAllowed(method, "GET, DELETE");
            };
        }
        if (route.startsWith("/books/") && route.endsWith("/reviews")) {
            only(method, "GET");
            known(q, Set.of("page"));
            Integer page = number(q, "page");
            return json(200, library.reviews(caller, route.substring("/books/".length(), route.length() - "/reviews".length()),
                page == null ? 1 : page));
        }
        if (route.startsWith("/books/")) {
            String id = route.substring("/books/".length());
            return switch (method) {
                case "GET" -> json(200, library.get(caller, id));
                case "PATCH" -> json(200, library.update(caller, id, body(r, Map.class)));
                case "DELETE" -> {
                    library.delete(caller, id);
                    yield new Response(204, headers("application/json; charset=utf-8"), "");
                }
                default -> throw notAllowed(method, "GET, PATCH, DELETE");
            };
        }
        throw new Refusal(404, "no such path: " + path + " (see /docs)");
    }

    /** The body as JSON. The content type is required: with it a foreign web page cannot send a request in the owner's name. */
    private static <T> T body(Request r, Class<T> type) {
        String contentType = r.headers().getOrDefault("content-type", "");
        if (!contentType.toLowerCase().startsWith("application/json")) {
            throw new Refusal(415, "send the body as content-type: application/json");
        }
        try {
            Object value = JSON.readValue(r.body() == null ? "" : r.body(), Object.class);
            if (type.isInstance(value)) {
                return type.cast(value);
            }
        } catch (JsonProcessingException e) {
            throw new Refusal(400, "the body is not valid JSON");
        }
        throw new Refusal(400, "the body must be a JSON " + (type == List.class ? "array of books" : "object"));
    }

    private static Map<String, Object> page(Library.Page p) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", p.total());
        out.put("offset", p.offset());
        out.put("limit", p.limit());
        out.put("match", match(p));
        out.put("books", p.books());
        return out;
    }

    static String match(Library.Page p) {
        return p.total() == 0 ? "none" : p.match().name().toLowerCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------------------------------------------------- HTML

    private Response html(Caller caller, Request request, String path) {
        if (!"GET".equals(request.method()) && !"HEAD".equals(request.method())) {
            throw notAllowed(request.method(), "GET");
        }
        if (path.equals("/")) {
            Map<String, String> q = new LinkedHashMap<>(request.query());
            // An empty field of the form means that it was not filled in.
            q.values().removeIf(LibraryApi::blank);
            return allow(html(200, pages.list(caller, q, list(caller, startPage(q), FILTERS))),
                pages.listScriptSource());
        }
        if (path.equals("/stats")) {
            known(request.query(), Set.of("year"));
            return html(200, pages.stats(caller, library.stats(caller, number(request.query(), "year")), callsBySpan()));
        }
        if (path.startsWith("/books/")) {
            String id = path.substring("/books/".length());
            Integer page = number(request.query(), "reviews");
            Map<String, Object> book = library.get(caller, id);
            return html(200, pages.book(caller, book, library.authorsOf(caller, book), library.reviews(caller, id, page == null ? 1 : page),
                page != null, language(request)));
        }
        if (path.startsWith("/authors/")) {
            String id = path.substring("/authors/".length());
            return html(200, pages.author(caller, library.author(caller, id), library.booksOf(caller, id), language(request)));
        }
        if (path.equals("/login")) {
            return allow(html(200, pages.login()), pages.loginScriptSource());
        }
        if (path.equals("/docs")) {
            return allow(html(200, pages.docs(caller)), SCALAR + " " + pages.docsScriptSource());
        }
        if (path.equals("/icon.svg")) {
            Response r = new Response(200, headers("image/svg+xml"), pages.icon());
            r.headers().put("cache-control", "public, max-age=86400");
            return r;
        }
        if (path.equals("/openapi.yaml")) {
            return new Response(200, headers("application/yaml; charset=utf-8"), pages.openapi());
        }
        if (path.equals("/session")) {
            // The sign-in page sends the key here as a program would and gets the cookie.
            Response r = new Response(204, headers("text/plain; charset=utf-8"), "");
            r.headers().put("set-cookie", ownerKey.signIn(request.headers()));
            return r;
        }
        if (path.equals("/logout")) {
            Response r = new Response(302, headers("text/plain; charset=utf-8"), "");
            r.headers().put("location", "/");
            r.headers().put("set-cookie", OwnerKey.signOut());
            return r;
        }
        if (path.equals("/health")) {
            return new Response(200, headers("text/plain; charset=utf-8"), "ok");
        }
        throw new Refusal(404, "no such page: " + path);
    }

    /** The start page is a short list of the newest purchases until something is asked for. */
    private static Map<String, String> startPage(Map<String, String> query) {
        Map<String, String> q = new LinkedHashMap<>(query);
        q.putIfAbsent("limit", "10");
        return q;
    }

    /** krm-demo.org keeps the chosen skin in a cookie for all its subdomains; the pages follow it without a script. */
    private static Response skinned(Request r, Response page) {
        Matcher m = SKIN.matcher(r.headers().getOrDefault("cookie", ""));
        return m.find() ? new Response(page.status(), page.headers(),
            page.body().replaceFirst("<html lang=\"en\">", "<html lang=\"en\" data-skin=\"" + m.group(1) + "\">")) : page;
    }

    /** The language chosen here or on krm-demo.org, otherwise the first one of the browser: Russian or English. */
    private static String language(Request r) {
        Matcher m = LANG.matcher(r.headers().getOrDefault("cookie", ""));
        return m.find() ? m.group(1)
            : r.headers().getOrDefault("accept-language", "").toLowerCase(Locale.ROOT).startsWith("ru") ? "ru" : "en";
    }

    /** Calls of the Lambda today and in the last 7, 30 and 92 days; {@code null} if AWS does not tell: the page works without. */
    private List<Long> callsBySpan() {
        try {
            SortedMap<LocalDate, Long> byDay = calls.byDay();
            LocalDate tomorrow = LocalDate.now(LambdaCalls.ZONE).plusDays(1);
            return Stream.of(1, 7, 30, LambdaCalls.DAYS).map(days -> byDay.tailMap(tomorrow.minusDays(days)).values().stream()
                .mapToLong(Long::longValue).sum()).toList();
        } catch (RuntimeException e) {
            System.err.println("WARN no number of Lambda calls: " + e);
            return null;
        }
    }

    /** Lets a page run one more script and talk to this service. */
    private static Response allow(Response r, String script) {
        r.headers().computeIfPresent("content-security-policy",
            (k, v) -> v.replace("connect-src ", "connect-src 'self' ") + " " + script);
        return r;
    }

    private Response html(int status, String body) {
        Map<String, String> h = headers("text/html; charset=utf-8");
        h.put("content-security-policy",
            "default-src 'none'; style-src 'unsafe-inline'; font-src https://krm-demo.org; img-src 'self' data:; form-action 'self'; base-uri 'none'; frame-ancestors 'none'; "
                + "connect-src " + Pages.VISITS + "; script-src " + pages.siteScriptSources());
        return new Response(status, h, body);
    }

    // -------------------------------------------------------------------------------------------------------- common

    private Library.Page list(Caller caller, Map<String, String> q, Set<String> allowed) {
        known(q, allowed);
        Integer offset = number(q, "offset");
        Integer limit = number(q, "limit");
        return library.list(caller,
            new Library.Filter(value(q, "q"), value(q, "title"), value(q, "author"), value(q, "genre"),
                value(q, "series"), value(q, "place"), value(q, "event"), number(q, "year"), value(q, "status"), value(q, "format"),
                value(q, "language"), range(q, "written"), range(q, "published"), range(q, "epoch"), value(q, "sort")),
            offset == null ? 0 : offset, limit == null ? Library.DEFAULT_LIMIT : limit);
    }

    private static Library.Range range(Map<String, String> q, String name) {
        return new Library.Range(number(q, name + "_from"), number(q, name + "_to"));
    }

    private static void known(Map<String, String> query, Set<String> allowed) {
        List<String> unknown = query.keySet().stream().filter(k -> !allowed.contains(k)).sorted().toList();
        if (!unknown.isEmpty()) {
            throw new Refusal(400, "unknown parameter(s): " + String.join(", ", unknown)
                + " (allowed: " + String.join(", ", allowed.stream().sorted().toList()) + ")");
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String value(Map<String, String> q, String name) {
        String v = q.get(name);
        if (v != null && v.length() > MAX_WORDS) {
            throw new Refusal(400, name + " is too long");
        }
        return blank(v) ? null : v.strip();
    }

    private static Integer number(Map<String, String> q, String name) {
        String v = value(q, name);
        try {
            return v == null ? null : Integer.valueOf(v);
        } catch (NumberFormatException e) {
            throw new Refusal(400, name + " must be a whole number, got: " + v);
        }
    }

    private static void only(String method, String allowed) {
        if (!method.equals(allowed)) {
            throw notAllowed(method, allowed);
        }
    }

    private static Refusal notAllowed(String method, String allowed) {
        return new Refusal(405, "method " + method + " is not allowed here (use " + allowed + ")");
    }

    private Response failure(boolean api, int status, String message) {
        Response r = api ? json(status, Map.of("error", message)) : html(status, pages.error(status, message));
        if (status == 401) {
            r.headers().put("www-authenticate", "Bearer");
        }
        return r;
    }

    static Response json(int status, Object body) {
        try {
            return new Response(status, headers("application/json; charset=utf-8"), JSON.writeValueAsString(body));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Nothing is cached: the same address answers differently to the owner and to others. */
    static Map<String, String> headers(String contentType) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("content-type", contentType);
        h.put("cache-control", "no-store");
        h.put("x-content-type-options", "nosniff");
        h.put("referrer-policy", "no-referrer");
        return h;
    }
}
