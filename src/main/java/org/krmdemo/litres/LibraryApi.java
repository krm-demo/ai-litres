package org.krmdemo.litres;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * HTTP on top of the {@link Library}, independent of AWS Lambda: REST with JSON under {@code /api/v1}, HTML pages for
 * people everywhere else. It only translates; every rule about books is in the library.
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
    /** Swagger UI for the page /docs; pages/docs.html also pins the hashes of its two files. */
    private static final String SWAGGER_UI = "https://cdn.jsdelivr.net/npm/swagger-ui-dist@5.36.0/";
    private static final Set<String> FILTERS = Set.of("q", "title", "author", "genre", "series", "year", "status",
        "offset", "limit");

    static final ObjectMapper JSON = new ObjectMapper()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final Library library;
    private final OwnerKey ownerKey;
    private final Pages pages = new Pages();

    public LibraryApi(Library library, OwnerKey ownerKey) {
        this.library = library;
        this.ownerKey = ownerKey;
    }

    /** Answers one request; whatever goes wrong becomes an answer too. */
    public Response handle(Request r) {
        String path = r.path() == null || r.path().isEmpty() ? "/" : r.path();
        boolean api = path.equals("/api") || path.startsWith("/api/");
        try {
            Caller caller = ownerKey.caller(r.headers());
            return api ? rest(caller, r, path) : html(caller, r, path);
        } catch (Refusal e) {
            return failure(api, e.status(), e.getMessage());
        } catch (RuntimeException e) {
            // Logged for CloudWatch; the caller learns nothing about the inside.
            System.err.println("ERROR " + r.method() + " " + path + ": " + e);
            e.printStackTrace();
            return failure(api, 500, "internal error");
        }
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
        out.put("match", p.total() == 0 ? "none" : p.exact() ? "exact" : "similar");
        out.put("books", p.books());
        return out;
    }

    // ---------------------------------------------------------------------------------------------------------- HTML

    private Response html(Caller caller, Request request, String path) {
        if (!"GET".equals(request.method()) && !"HEAD".equals(request.method())) {
            throw notAllowed(request.method(), "GET");
        }
        if (path.equals("/")) {
            return html(200, pages.list(caller, request.query(), list(caller, request.query(), FILTERS)));
        }
        if (path.equals("/stats")) {
            known(request.query(), Set.of("year"));
            return html(200, pages.stats(caller, library.stats(caller, number(request.query(), "year"))));
        }
        if (path.startsWith("/books/")) {
            return html(200, pages.book(caller, library.get(caller, path.substring("/books/".length()))));
        }
        if (path.equals("/login")) {
            return allow(html(200, pages.login()), "connect-src 'self'; script-src " + pages.loginScriptSource());
        }
        if (path.equals("/docs")) {
            Response r = html(200, pages.docs(caller));
            r.headers().computeIfPresent("content-security-policy",
                (k, v) -> v.replace("style-src", "style-src " + SWAGGER_UI + "swagger-ui.css"));
            return allow(r, "img-src 'self' data:; connect-src 'self'; script-src " + SWAGGER_UI + "swagger-ui-bundle.js "
                + pages.docsScriptSource());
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

    /** Adds rules to the Content-Security-Policy of a page; without them a page runs no script at all. */
    private static Response allow(Response r, String rules) {
        r.headers().computeIfPresent("content-security-policy", (k, v) -> v + "; " + rules);
        return r;
    }

    private static Response html(int status, String body) {
        Map<String, String> h = headers("text/html; charset=utf-8");
        h.put("content-security-policy",
            "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
        return new Response(status, h, body);
    }

    // -------------------------------------------------------------------------------------------------------- common

    private Library.Page list(Caller caller, Map<String, String> q, Set<String> allowed) {
        known(q, allowed);
        Integer offset = number(q, "offset");
        Integer limit = number(q, "limit");
        return library.list(caller,
            new Library.Filter(value(q, "q"), value(q, "title"), value(q, "author"), value(q, "genre"),
                value(q, "series"), number(q, "year"), value(q, "status")),
            offset == null ? 0 : offset, limit == null ? Library.DEFAULT_LIMIT : limit);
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
        if (v != null && v.length() > 200) {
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

    private static Response json(int status, Object body) {
        try {
            return new Response(status, headers("application/json; charset=utf-8"), JSON.writeValueAsString(body));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Nothing is cached: the same address answers differently to the owner and to others. */
    private static Map<String, String> headers(String contentType) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("content-type", contentType);
        h.put("cache-control", "no-store");
        h.put("x-content-type-options", "nosniff");
        h.put("referrer-policy", "no-referrer");
        return h;
    }
}
