package org.krmdemo.litres;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * The library for AI assistants: a server of the Model Context Protocol (https://modelcontextprotocol.io) at {@code /mcp}.
 * Like {@link LibraryApi} it only translates; every rule about books is in the {@link Library}.
 *
 * <p>It only reads, and it answers everybody as a visitor: a key or a cookie is not even looked at. It keeps nothing between
 * two requests and answers each with one JSON object, so it speaks both the version 2026-07-28, which is made that way,
 * and the versions before it that begin with {@code initialize}.
 */
final class McpServer {

    static final String PATH = "/mcp";
    static final String VERSION = "2026-07-28";
    /** The versions that begin with "initialize", newest first. */
    static final List<String> OLDER = List.of("2025-11-25", "2025-06-18", "2025-03-26");

    private static final String SITE = "https://books.krm-demo.org";
    private static final String META = "io.modelcontextprotocol/";
    private static final Map<String, Object> SERVER = Map.of("name", "ai-litres", "title", "krm-demo / books", "version", "1",
        "websiteUrl", SITE);
    /** The tools change only with a release. */
    private static final int FRESH_MS = 3_600_000;
    private static final int BOOKS = 10;
    private static final int MAX_BOOKS = 50;

    private static final int NOT_JSON = -32700;
    private static final int WRONG_REQUEST = -32600;
    private static final int NO_METHOD = -32601;
    private static final int WRONG_PARAMS = -32602;
    private static final int INTERNAL = -32603;
    private static final int OTHER_HEADER = -32020;
    private static final int OTHER_VERSION = -32022;

    private static final String INSTRUCTIONS = """
        A personal library of about 1,500 books, most of them in Russian: what its owner bought and read. Use it to find out \
        whether the library has a book, or which of its books are about a place, a time, an event or a hero. \
        It has facts about the books, short reviews and links, never the text of a book. \
        When you name a book, link its page.""";

    private static final List<Map<String, Object>> TOOLS = List.of(
        tool("search_books", "Search the library", """
            Finds books in this personal library by what is known about them: title, author, heroes, places, rivers, years, \
            historical events, plot. For a book that the user only remembers vaguely, put everything they said into `query`: \
            names, places, time, what happens. Names and key words work better than whole sentences, and Russian ones better \
            than English ones, because most books are Russian. The answer says in `match` how good it is: `exact`, `similar` \
            (typos forgiven), `partial` (the books have most of the words, best first) or `none`. \
            When the right book is not there, try again with fewer or other words.""",
            Map.of("type", "object", "additionalProperties", false, "properties", ordered(
                "query", text("Anything about the book, e.g. \"сыщик Лыков Якутия золото 1914\""),
                "title", text("Only books with these words in the title"),
                "author", text("Only books by this author"),
                "place", text("Only books set in this place: a city, a country, a region, a river, mountains, a sea"),
                "event", text("Only books about this historical event, e.g. \"Крымская война\""),
                "genre", text("Only this litres genre, in Russian, e.g. \"исторические детективы\""),
                "described_from", year("Only books about this year or later (when the story happens, not when it was written); negative is BCE"),
                "described_to", year("Only books about this year or earlier"),
                "limit", Map.of("type", "integer", "minimum", 1, "maximum", MAX_BOOKS, "default", BOOKS, "description", "Books in one answer"),
                "offset", Map.of("type", "integer", "minimum", 0, "default", 0, "description", "Books to skip, to read on")))),
        tool("get_book", "Read about one book", """
            Everything the library tells about one book: its review, heroes, places, years, events, ratings, and the owner's own \
            review if there is one. Not the text of the book.""",
            Map.of("type", "object", "additionalProperties", false, "required", List.of("id"), "properties", Map.of(
                "id", text("The id of the book, from search_books")))));

    /** Fields of a book that tell an assistant nothing. */
    private static final Set<String> TECHNICAL = Set.of("litres_id", "title_alt", "source", "on_sale_at", "isbn", "rightholder",
        "length_raw", "art_type", "cover", "reader_words", "indexed_on");

    private final Library library;

    McpServer(Library library) {
        this.library = library;
    }

    /** A request that breaks the protocol; what a tool refuses is an answer of the tool instead. */
    private static final class Wrong extends RuntimeException {

        private final int status;
        private final int code;
        private final transient Object data;

        Wrong(int status, int code, String message, Object data) {
            super(message, null, false, false);
            this.status = status;
            this.code = code;
            this.data = data;
        }

        Wrong(int code, String message) {
            this(400, code, message, null);
        }
    }

    /** Answers one HTTP request to {@link #PATH}. */
    LibraryApi.Response handle(LibraryApi.Request r) {
        if (!"POST".equals(r.method())) {
            LibraryApi.Response not = error(null, new Wrong(405, WRONG_REQUEST, "this address is for AI assistants (MCP) and takes only POST", null));
            not.headers().put("allow", "POST");
            return not;
        }
        JsonNode id = null;
        try {
            origin(r.headers().get("origin"));
            JsonNode message = parse(r.body());
            if (!message.has("id") || !message.has("method")) {
                // A notification, or an answer to a question that this server never asks.
                return new LibraryApi.Response(202, LibraryApi.headers("application/json"), "");
            }
            if (!message.get("id").isTextual() && !message.get("id").isIntegralNumber()) {
                throw new Wrong(WRONG_REQUEST, "id must be a string or a whole number");
            }
            id = message.get("id");
            String method = message.get("method").asText();
            JsonNode params = message.path("params");
            boolean stateless = isStateless(r, method, params);
            if (stateless) {
                check(r.headers(), method, params);
            } else {
                String version = r.headers().get("mcp-protocol-version");
                if (version != null && !OLDER.contains(version) && !method.equals("initialize")) {
                    throw unsupported(version);
                }
            }
            Map<String, Object> result = new LinkedHashMap<>();
            if (stateless) {
                result.put("resultType", "complete");
                result.put("_meta", Map.of(META + "serverInfo", SERVER));
            }
            answer(method, params, stateless, result);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("jsonrpc", "2.0");
            out.put("id", id);
            out.put("result", result);
            return LibraryApi.json(200, out);
        } catch (Wrong e) {
            return error(id, e);
        } catch (RuntimeException e) {
            // Logged for CloudWatch; the caller learns nothing about the inside.
            System.err.println("ERROR MCP: " + e);
            e.printStackTrace();
            return error(id, new Wrong(500, INTERNAL, "internal error", null));
        }
    }

    private void answer(String method, JsonNode params, boolean stateless, Map<String, Object> result) {
        switch (method) {
            case "tools/list" -> {
                result.put("tools", TOOLS);
                fresh(stateless, result);
            }
            case "tools/call" -> call(params, result);
            case "server/discover" -> {
                result.put("supportedVersions", List.of(VERSION));
                result.put("capabilities", Map.of("tools", Map.of()));
                result.put("instructions", INSTRUCTIONS);
                fresh(stateless, result);
            }
            case "initialize", "ping" -> {
                if (stateless) {
                    throw noMethod(method, true);
                }
                if (method.equals("initialize")) {
                    String asked = params.path("protocolVersion").asText();
                    result.put("protocolVersion", OLDER.contains(asked) ? asked : OLDER.getFirst());
                    result.put("capabilities", Map.of("tools", Map.of()));
                    result.put("serverInfo", SERVER);
                    result.put("instructions", INSTRUCTIONS);
                }
            }
            default -> throw noMethod(method, stateless);
        }
    }

    private static Wrong noMethod(String method, boolean stateless) {
        return new Wrong(stateless ? 404 : 200, NO_METHOD, "Method not found: " + method, null);
    }

    private static void fresh(boolean stateless, Map<String, Object> result) {
        if (stateless) {
            result.put("ttlMs", FRESH_MS);
            result.put("cacheScope", "public");
        }
    }

    // ------------------------------------------------------------------------------------------------------ the protocol

    /**
     * The protocol asks for this check against web pages that reach a server through somebody's browser. This server is public
     * and knows no sign-in, so a page can learn nothing here that it could not ask by itself: every https page may.
     */
    private static void origin(String origin) {
        if (origin != null && !origin.startsWith("https://") && !origin.matches("http://(localhost|127\\.0\\.0\\.1)(:\\d+)?")) {
            throw new Wrong(403, WRONG_REQUEST, "wrong Origin", null);
        }
    }

    private static JsonNode parse(String body) {
        JsonNode message;
        try {
            message = LibraryApi.JSON.readTree(body == null ? "" : body);
        } catch (JsonProcessingException e) {
            throw new Wrong(NOT_JSON, "the body is not valid JSON");
        }
        if (!message.isObject() || !"2.0".equals(message.path("jsonrpc").asText())) {
            throw new Wrong(WRONG_REQUEST, "the body must be one JSON-RPC 2.0 message");
        }
        return message;
    }

    /** Since 2026-07-28 every request says its version by itself; before, only "initialize" did. */
    private static boolean isStateless(LibraryApi.Request r, String method, JsonNode params) {
        return params.path("_meta").has(META + "protocolVersion") || r.headers().containsKey("mcp-method")
            || VERSION.equals(r.headers().get("mcp-protocol-version")) || method.equals("server/discover");
    }

    /** What 2026-07-28 wants to be the same in the headers and in the body. */
    private static void check(Map<String, String> headers, String method, JsonNode params) {
        JsonNode version = params.path("_meta").path(META + "protocolVersion");
        if (!version.isTextual() || !params.path("_meta").path(META + "clientCapabilities").isObject()) {
            throw new Wrong(WRONG_PARAMS, "_meta needs " + META + "protocolVersion and " + META + "clientCapabilities");
        }
        same("MCP-Protocol-Version", headers.get("mcp-protocol-version"), version.asText());
        if (!version.asText().equals(VERSION)) {
            throw unsupported(version.asText());
        }
        same("Mcp-Method", headers.get("mcp-method"), method);
        if (method.equals("tools/call")) {
            same("Mcp-Name", decoded(headers.get("mcp-name")), params.path("name").asText());
        }
    }

    private static void same(String header, String value, String body) {
        if (!body.equals(value)) {
            throw new Wrong(OTHER_HEADER, "Header mismatch: " + header + (value == null ? " is missing" : " does not match the body"));
        }
    }

    /** A header value that is not plain ASCII comes as =?base64?...?=. */
    private static String decoded(String header) {
        if (header == null || !header.startsWith("=?base64?") || !header.endsWith("?=") || header.length() < 11) {
            return header;
        }
        try {
            return new String(Base64.getDecoder().decode(header.substring(9, header.length() - 2)), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new Wrong(OTHER_HEADER, "Header mismatch: Mcp-Name is not valid Base64");
        }
    }

    private static Wrong unsupported(String version) {
        return new Wrong(400, OTHER_VERSION, "Unsupported protocol version", Map.of("supported", List.of(VERSION), "requested", version));
    }

    private static LibraryApi.Response error(JsonNode id, Wrong e) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", e.code);
        error.put("message", e.getMessage());
        if (e.data != null) {
            error.put("data", e.data);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jsonrpc", "2.0");
        if (id != null) {
            out.put("id", id);
        }
        out.put("error", error);
        return LibraryApi.json(e.status, out);
    }

    // --------------------------------------------------------------------------------------------------------- the tools

    private void call(JsonNode params, Map<String, Object> result) {
        String name = params.path("name").asText();
        JsonNode arguments = params.path("arguments");
        Map<String, Object> tool = TOOLS.stream().filter(t -> t.get("name").equals(name)).findFirst()
            .orElseThrow(() -> new Wrong(WRONG_PARAMS, "Unknown tool: " + name));
        String text;
        boolean refused = false;
        try {
            known(arguments, ((Map<?, ?>) ((Map<?, ?>) tool.get("inputSchema")).get("properties")).keySet());
            text = LibraryApi.JSON.writeValueAsString(name.equals("get_book") ? book(arguments) : search(arguments));
        } catch (Refusal e) {
            // The assistant reads it and can ask better.
            text = e.getMessage();
            refused = true;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        result.put("content", List.of(Map.of("type", "text", "text", text)));
        result.put("isError", refused);
    }

    private Map<String, Object> search(JsonNode a) {
        Library.Filter filter = new Library.Filter(string(a, "query"), string(a, "title"), string(a, "author"), string(a, "genre"), null,
            string(a, "place"), string(a, "event"), null, null, null, null, null, Library.Range.ANY, Library.Range.ANY,
            new Library.Range(number(a, "described_from", null), number(a, "described_to", null)), null);
        int limit = number(a, "limit", BOOKS);
        if (limit > MAX_BOOKS) {
            throw new Refusal(400, "limit must be at most " + MAX_BOOKS);
        }
        Library.Page page = library.list(Caller.ANONYMOUS, filter, number(a, "offset", 0), limit);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.total());
        out.put("match", LibraryApi.match(page));
        List<Map<String, Object>> books = new ArrayList<>();
        for (Map<String, Object> b : page.books()) {
            Map<String, Object> book = new LinkedHashMap<>();
            for (String field : List.of("id", "title", "authors", "series", "genres", "date_written_at", "gist")) {
                put(book, field, b.get(field));
            }
            put(book, "places", names(b, "places"));
            put(book, "years_described", years(b));
            put(book, "events", names(b, "events"));
            put(book, "rating", b.get("rating_avg"));
            put(book, "found_in", page.found().get(String.valueOf(b.get("id"))));
            links(book, b);
            books.add(book);
        }
        out.put("books", books);
        return out;
    }

    private Map<String, Object> book(JsonNode a) {
        Map<String, Object> b = library.get(Caller.ANONYMOUS, string(a, "id"));
        Map<String, Object> book = new LinkedHashMap<>();
        b.forEach((field, value) -> {
            if (!TECHNICAL.contains(field)) {
                put(book, field, value);
            }
        });
        put(book, "places", names(b, "places"));
        put(book, "events", names(b, "events"));
        links(book, b);
        return book;
    }

    /** The page here, and the one at litres. */
    private static void links(Map<String, Object> book, Map<String, Object> b) {
        book.remove("url");
        book.put("page", SITE + "/books/" + b.get("id"));
        put(book, "litres", b.get("url"));
    }

    /** The first name of each place or event; one that is only mentioned is for the search. */
    private static List<String> names(Map<String, Object> book, String field) {
        return parts(book, field).stream().filter(p -> !"mentioned".equals(p.get("role")))
            .map(p -> String.valueOf(((List<?>) p.get("names")).getFirst())).toList();
    }

    private static List<String> years(Map<String, Object> book) {
        return parts(book, "periods").stream()
            .map(p -> p.get("from").equals(p.get("to")) ? "" + p.get("from") : p.get("from") + ".." + p.get("to")).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> parts(Map<String, Object> book, String field) {
        return book.get(field) instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
    }

    private static void put(Map<String, Object> out, String field, Object value) {
        if (value == null || value instanceof List<?> l && l.isEmpty()) {
            out.remove(field);
        } else {
            out.put(field, value);
        }
    }

    private static void known(JsonNode arguments, Set<?> allowed) {
        if (!arguments.isMissingNode() && !arguments.isNull() && !arguments.isObject()) {
            throw new Refusal(400, "arguments must be a JSON object");
        }
        List<String> unknown = arguments.propertyStream().map(Map.Entry::getKey).filter(k -> !allowed.contains(k)).toList();
        if (!unknown.isEmpty()) {
            throw new Refusal(400, "unknown argument(s): " + String.join(", ", unknown) + " (allowed: "
                + String.join(", ", allowed.stream().map(String::valueOf).sorted().toList()) + ")");
        }
    }

    private static String string(JsonNode arguments, String name) {
        JsonNode v = arguments.path(name);
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        if (!v.isValueNode()) {
            throw new Refusal(400, name + " must be a string");
        }
        if (v.asText().length() > LibraryApi.MAX_WORDS) {
            throw new Refusal(400, name + " is too long: at most " + LibraryApi.MAX_WORDS + " characters");
        }
        return v.asText().isBlank() ? null : v.asText().strip();
    }

    private static Integer number(JsonNode arguments, String name, Integer otherwise) {
        JsonNode v = arguments.path(name);
        if (v.isMissingNode() || v.isNull()) {
            return otherwise;
        }
        if (!v.isNumber() || !v.canConvertToExactIntegral() || !v.canConvertToInt()) {
            throw new Refusal(400, name + " must be a whole number");
        }
        return v.intValue();
    }

    // ----------------------------------------------------------------------------------------- the description of the tools

    private static Map<String, Object> tool(String name, String title, String description, Map<String, Object> input) {
        return ordered("name", name, "title", title, "description", description, "inputSchema", input,
            // An assistant need not ask its user before it only reads.
            "annotations", Map.of("readOnlyHint", true, "destructiveHint", false, "idempotentHint", true, "openWorldHint", false));
    }

    private static Map<String, Object> text(String description) {
        return Map.of("type", "string", "maxLength", LibraryApi.MAX_WORDS, "description", description);
    }

    private static Map<String, Object> year(String description) {
        return Map.of("type", "integer", "description", description);
    }

    private static Map<String, Object> ordered(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], pairs[i + 1]);
        }
        return out;
    }
}
