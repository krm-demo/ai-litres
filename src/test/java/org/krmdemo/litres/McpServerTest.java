package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.amazonaws.services.lambda.runtime.Context;
import com.fasterxml.jackson.databind.JsonNode;

/** The MCP server from the HTTP request down, on the books of {@link LibraryApiTest}: only book 101 is public. */
class McpServerTest {

    static final String META = """
        "_meta": {"io.modelcontextprotocol/protocolVersion": "%s", "io.modelcontextprotocol/clientCapabilities": {}}""";

    final LibraryApiTest library = new LibraryApiTest();

    @BeforeEach
    void setUp() {
        library.setUp();
        library.describeBooks();
    }

    @AfterEach
    void tearDown() {
        library.tearDown();
    }

    LibraryApi.Response send(String method, Map<String, String> headers, String body) {
        return library.api.handle(new LibraryApi.Request(method, "/mcp", headers, Map.of(), body));
    }

    /** As clients did before 2026-07-28. */
    LibraryApi.Response older(String method, String params) {
        return send("POST", Map.of("mcp-protocol-version", "2025-11-25"),
            "{\"jsonrpc\": \"2.0\", \"id\": 1, \"method\": \"" + method + "\", \"params\": " + params + "}");
    }

    LibraryApi.Response stateless(String version, String method, String name, Map<String, String> other) {
        Map<String, String> headers = new HashMap<>(Map.of("mcp-protocol-version", version, "mcp-method", method));
        if (name != null) {
            headers.put("mcp-name", name);
        }
        headers.putAll(other);
        return send("POST", headers, "{\"jsonrpc\": \"2.0\", \"id\": \"a\", \"method\": \"" + method + "\", \"params\": {"
            + (name == null ? "" : "\"name\": \"get_book\", \"arguments\": {\"id\": \"101\"}, ") + META.formatted(version) + "}}");
    }

    JsonNode tool(String name, String arguments) {
        var r = older("tools/call", "{\"name\": \"" + name + "\", \"arguments\": " + arguments + "}");
        assertEquals(200, r.status(), r.body());
        return LibraryApiTest.json(r).get("result");
    }

    JsonNode answer(String name, String arguments) throws Exception {
        JsonNode result = tool(name, arguments);
        assertFalse(result.get("isError").asBoolean(), result.toString());
        return LibraryApi.JSON.readTree(result.at("/content/0/text").asText());
    }

    static int code(LibraryApi.Response r) {
        return LibraryApiTest.json(r).at("/error/code").asInt();
    }

    @Test
    void anOlderClientBeginsWithInitialize() {
        for (String version : McpServer.OLDER) {
            JsonNode r = LibraryApiTest.json(older("initialize", "{\"protocolVersion\": \"" + version + "\"}")).get("result");
            assertEquals(version, r.get("protocolVersion").asText());
            assertTrue(r.at("/capabilities/tools").isObject());
        }
        assertEquals("2025-11-25", LibraryApiTest.json(older("initialize", "{\"protocolVersion\": \"2024-11-05\"}"))
            .at("/result/protocolVersion").asText());
        var note = send("POST", Map.of(), "{\"jsonrpc\": \"2.0\", \"method\": \"notifications/initialized\"}");
        assertEquals(202, note.status());
        assertEquals("", note.body());
        assertEquals("{}", LibraryApiTest.json(older("ping", "{}")).get("result").toString());
        assertEquals(-32601, code(older("resources/list", "{}")));
        assertEquals(400, send("POST", Map.of("mcp-protocol-version", "1999-01-01"),
            "{\"jsonrpc\": \"2.0\", \"id\": 1, \"method\": \"tools/list\"}").status());
    }

    @Test
    void aClientOf2026AsksWithoutInitialize() {
        JsonNode found = LibraryApiTest.json(stateless(McpServer.VERSION, "server/discover", null, Map.of())).get("result");
        assertEquals("complete", found.get("resultType").asText());
        assertEquals(McpServer.VERSION, found.at("/supportedVersions/0").asText());
        assertEquals("public", found.get("cacheScope").asText());
        assertEquals(2, LibraryApiTest.json(stateless(McpServer.VERSION, "tools/list", null, Map.of())).at("/result/tools").size());
        var book = stateless(McpServer.VERSION, "tools/call", "get_book", Map.of());
        assertTrue(book.body().contains("Мастер и Маргарита") && book.body().contains("\"id\":\"a\""), book.body());
        assertEquals(200, stateless(McpServer.VERSION, "tools/call", "=?base64?Z2V0X2Jvb2s=?=", Map.of()).status());

        for (Map<String, String> wrong : List.of(Map.of("mcp-method", "tools/list"), Map.of("mcp-name", "other"),
            Map.of("mcp-name", "=?base64?!?="), Map.of("mcp-protocol-version", "2025-11-25"))) {
            var r = stateless(McpServer.VERSION, "tools/call", "get_book", wrong);
            assertEquals(400, r.status());
            assertEquals(-32020, code(r), wrong.toString());
        }
        var future = stateless("2030-01-01", "tools/list", null, Map.of());
        assertEquals(400, future.status());
        assertEquals(-32022, code(future));
        assertEquals(McpServer.VERSION, LibraryApiTest.json(future).at("/error/data/supported/0").asText());
        var unknown = stateless(McpServer.VERSION, "initialize", null, Map.of());
        assertEquals(404, unknown.status());
        assertEquals(-32601, code(unknown));
        assertEquals(-32602, code(send("POST", Map.of("mcp-method", "tools/list"), "{\"jsonrpc\": \"2.0\", \"id\": 1, \"method\": \"tools/list\"}")));
    }

    @Test
    void whatIsNotTheProtocolIsRefused() {
        assertEquals(405, send("GET", Map.of(), null).status());
        assertEquals("POST", send("DELETE", Map.of(), null).headers().get("allow"));
        assertEquals(-32700, code(send("POST", Map.of(), "{")));
        assertEquals(-32600, code(send("POST", Map.of(), "[]")));
        assertEquals(-32600, code(send("POST", Map.of(), "")));
        assertEquals(-32600, code(send("POST", Map.of(), "{\"jsonrpc\": \"2.0\", \"id\": null, \"method\": \"ping\"}")));
        assertEquals(-32602, code(older("tools/call", "{\"name\": \"delete_book\"}")));
        String ping = "{\"jsonrpc\": \"2.0\", \"id\": 1, \"method\": \"ping\"}";
        assertEquals(403, send("POST", Map.of("origin", "http://evil.example"), ping).status());
        assertEquals(200, send("POST", Map.of("origin", "https://claude.ai"), ping).status());
    }

    @Test
    void theToolsFindAndDescribeABook() throws Exception {
        JsonNode found = answer("search_books", "{\"query\": \"Воланд в Москве\", \"limit\": 5}");
        assertEquals("exact", found.get("match").asText());
        JsonNode book = found.at("/books/0");
        assertEquals("https://books.krm-demo.org/books/101", book.get("page").asText());
        assertEquals("https://www.litres.ru/book/x/master-101/", book.get("litres").asText());
        assertEquals("[\"Москва\",\"Ершалаим\"]", book.get("places").toString());
        assertEquals("[\"1929..1937\",\"30..33\"]", book.get("years_described").toString());
        assertEquals("none", answer("search_books", "{\"query\": \"кулинария\"}").get("match").asText());
        assertEquals("Роман о визите дьявола.", answer("get_book", "{\"id\": \"101\"}").get("review_ru").asText());
        assertEquals(1, answer("search_books", "{}").get("total").asInt());

        for (String wrong : List.of("{\"colour\": \"red\"}", "{\"limit\": 51}", "{\"limit\": \"x\"}", "{\"query\": [1]}", "{\"query\": \"!\"}",
            "{\"query\": \"" + "x".repeat(201) + "\"}", "[]")) {
            assertTrue(tool("search_books", wrong).get("isError").asBoolean(), wrong);
        }
    }

    @Test
    void everybodyIsAVisitorEvenWithTheKey() throws Exception {
        String call = "{\"jsonrpc\": \"2.0\", \"id\": 1, \"method\": \"tools/call\", \"params\": {\"name\": \"%s\", \"arguments\": %s}}";
        Map<String, String> key = Map.of("authorization", "Bearer " + LibraryApiTest.KEY);
        assertTrue(send("POST", key, call.formatted("get_book", "{\"id\": \"102\"}")).body().contains("no book with id 102"));
        assertEquals("none", answer("search_books", "{\"query\": \"Крым\"}").get("match").asText());
        String book = send("POST", key, call.formatted("get_book", "{\"id\": \"101\"}")).body();
        for (String hidden : Library.OWNER_ONLY) {
            assertFalse(book.contains(hidden + "\\\""), hidden);
        }
        assertFalse(book.contains("примус"));
        assertEquals(200, send("POST", Map.of("authorization", "Bearer wrong"), call.formatted("get_book", "{\"id\": \"101\"}")).status());
    }

    @Test
    void theOpenDoorOfTheLambdaLeadsOnlyToTheMcpServer() {
        Context open = (Context) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Context.class},
            (p, m, a) -> m.getName().equals("getInvokedFunctionArn") ? "arn:aws:lambda:us-east-1:1:function:ai-litres-api:mcp" : null);
        assertEquals(404, new LibraryHandler().handleRequest(Map.of("rawPath", "/login"), open).get("statusCode"));
        assertEquals(405, new LibraryHandler().handleRequest(Map.of("rawPath", "/mcp"), open).get("statusCode"));
        assertEquals(200, new LibraryHandler().handleRequest(Map.of("rawPath", "/login"), null).get("statusCode"));
    }
}
