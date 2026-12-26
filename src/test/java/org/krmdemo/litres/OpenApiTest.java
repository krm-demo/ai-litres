package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;

/** Keeps openapi.yaml and the API in step: a path, method, parameter, field or status on one side only fails here. */
class OpenApiTest {

    static final String BOOKS = LibraryApiTest.BOOKS;

    final LibraryApiTest library = new LibraryApiTest();
    JsonNode spec;

    @BeforeEach
    void setUp() throws Exception {
        library.setUp();
        spec = new YAMLMapper().readTree(library.anonymous("/openapi.yaml").body());
    }

    @AfterEach
    void tearDown() {
        library.tearDown();
    }

    @Test
    void everyPathOfTheCodeIsDescribed() throws Exception {
        String code = Files.readString(Path.of("src/main/java/org/krmdemo/litres/LibraryApi.java"));
        Set<String> routes = new TreeSet<>();
        Pattern.compile("route\\.(equals|startsWith|endsWith)\\(\"([^\"]+)\"\\)").matcher(code).results()
            .forEach(m -> routes.add("/api/v1" + switch (m.group(1)) {
                case "equals" -> m.group(2);
                case "startsWith" -> m.group(2) + "{id}";
                default -> "/books/{id}" + m.group(2);
            }));
        assertEquals(routes, names(spec.get("paths")));
    }

    @Test
    void theDescribedMethodsAreTheAllowedOnes() {
        for (String path : names(spec.get("paths"))) {
            for (String method : List.of("GET", "POST", "PUT", "PATCH", "DELETE")) {
                int status = library.owner(method, path.replace("{id}", "999"), null).status();
                boolean described = spec.get("paths").get(path).has(method.toLowerCase());
                assertEquals(described, status != 405, method + " " + path + " answers " + status);
            }
        }
    }

    @Test
    void theDescribedParametersAreTheAllowedOnes() {
        for (String path : List.of(BOOKS, BOOKS + "/search", BOOKS + "/{id}/reviews", "/api/v1/stats")) {
            Set<String> described = new TreeSet<>();
            spec.get("paths").get(path).get("get").get("parameters").forEach(p -> described.add(resolve(p).get("name").asText()));
            String error = error(library.owner("GET", path.replace("{id}", "101") + "?nothing=1" + (path.endsWith("search") ? "&title=x" : ""), null));
            assertTrue(error.endsWith("(allowed: " + String.join(", ", described) + ")"), path + ": " + error);
        }
        JsonNode limit = spec.at("/components/parameters/limit/schema");
        assertEquals(Library.MAX_LIMIT, limit.get("maximum").asInt());
        assertEquals(Library.DEFAULT_LIMIT, limit.get("default").asInt());
        assertEquals(Library.MAX_IMPORT, spec.get("paths").get(BOOKS + "/import")
            .at("/post/requestBody/content/application~1json/schema/maxItems").asInt());
    }

    @Test
    void theDescribedFieldsAreTheFieldsOfABook() {
        JsonNode fields = spec.at("/components/schemas/Book/properties");
        assertEquals(List.copyOf(BookFields.TYPES.keySet()), namesInOrder(fields));
        BookFields.TYPES.forEach((name, type) -> {
            JsonNode field = fields.get(name);
            String expected = switch (type) {
                case NUMBER, PERCENT, STARS -> "integer";
                case FLAG -> "boolean";
                case RATING -> "number";
                case TEXTS, DOWNLOADS, PLACES, PERIODS, EVENTS, PEOPLE, KEYWORDS, SENT -> "array";
                case PICTURE -> "object";
                default -> "string";
            };
            assertTrue(types(field).contains(expected), name + " is " + type);
            assertEquals(type == BookFields.Type.DATE, "date".equals(field.path("format").asText()), name);
        });
        List<String> author = new java.util.ArrayList<>(AuthorFields.TYPES.keySet());
        author.add("books");
        assertEquals(author, namesInOrder(spec.at("/components/schemas/Author/properties")));
        assertEquals(BookFields.STATUSES, enumOf(fields.get("status")));
        assertEquals(BookFields.STATUSES, enumOf(spec.at("/components/schemas/Status")));
        assertEquals(BookFields.FORMATS, enumOf(fields.get("format")));
        assertEquals(BookFields.BASES, enumOf(fields.get("index_basis")));
        spec.get("paths").get(BOOKS).get("get").get("parameters").forEach(p -> {
            if (p.path("name").asText().equals("sort")) {
                assertEquals(new TreeSet<>(Library.SORTS), enumOf(p.get("schema")));
            }
        });
    }

    @Test
    void theAnswersAreAsDescribed() {
        String book = BOOKS + "/{id}";
        answers(200, "GET", BOOKS, BOOKS, null);
        answers(200, "GET", BOOKS + "/search", BOOKS + "/search?title=Маргорита", null);
        answers(200, "GET", book, BOOKS + "/101", null);
        answers(200, "GET", "/api/v1/stats", "/api/v1/stats", null);
        answers(200, "GET", "/api/v1/usage", "/api/v1/usage", null);
        answers(200, "GET", "/api/v1/suggestions", "/api/v1/suggestions", null);
        answers(200, "GET", "/api/v1/stats", "/api/v1/stats?year=2021", null);
        String described = resolve(spec.get("paths").get(book).at("/get/responses/200"))
            .at("/content/application~1json/example/places").toString();
        answers(200, "PATCH", book, BOOKS + "/102", "{\"places\": " + described + ", \"rating_avg\": 4.5}");
        answers(200, "PATCH", book, BOOKS + "/102", example(book, "patch"));
        answers(201, "POST", BOOKS, BOOKS, example(BOOKS, "post"));
        answers(200, "POST", BOOKS + "/import", BOOKS + "/import", "[{\"litres_id\": 8}, {\"litres_id\": 9, \"title\": \"x\"}]");
        assertEquals(0, LibraryApiTest.json(library.owner("POST", BOOKS + "/import", example(BOOKS + "/import", "post")))
            .get("rejected").size());
        String reviews = BOOKS + "/{id}/reviews";
        answers(200, "GET", reviews, BOOKS + "/101/reviews", null);
        answers(200, "POST", "/api/v1/reviews/import", "/api/v1/reviews/import", example("/api/v1/reviews/import", "post"));
        answers(200, "POST", "/api/v1/reviews/import", "/api/v1/reviews/import", "[{\"id\": \"999\", \"reviews\": []}, 5]");
        assertEquals(1, LibraryApiTest.json(library.anonymous(BOOKS + "/101/reviews")).get("total").asInt());
        answers(200, "GET", reviews, BOOKS + "/101/reviews?page=1", null);
        answers(400, "GET", reviews, BOOKS + "/101/reviews?page=0", null);
        answers(404, "GET", reviews, BOOKS + "/101/reviews?page=2", null);
        answers(413, "POST", "/api/v1/reviews/import", "/api/v1/reviews/import", "[" + "0,".repeat(Library.MAX_IMPORT) + "0]");
        String authors = "/api/v1/authors";
        String author = authors + "/{id}";
        answers(200, "POST", authors + "/import", authors + "/import", example(authors + "/import", "post"));
        answers(200, "POST", authors + "/import", authors + "/import", "[{\"id\": \"x\"}, 5]");
        answers(413, "POST", authors + "/import", authors + "/import", "[" + "0,".repeat(Library.MAX_IMPORT) + "0]");
        answers(200, "GET", authors, authors, null);
        answers(400, "GET", authors, authors + "?name=x", null);
        answers(200, "GET", author, authors + "/mikhail-bulgakov", null);
        answers(404, "GET", author, authors + "/nobody", null);
        answers(204, "DELETE", author, authors + "/mikhail-bulgakov", null);
        answers(404, "DELETE", author, authors + "/mikhail-bulgakov", null);
        answers(204, "DELETE", book, BOOKS + "/103", null);

        answers(400, "GET", BOOKS, BOOKS + "?limit=0", null);
        answers(400, "GET", BOOKS + "/search", BOOKS + "/search", null);
        answers(400, "GET", "/api/v1/stats", "/api/v1/stats?year=x", null);
        answers(400, "POST", BOOKS, BOOKS, "{}");
        answers(400, "PATCH", book, BOOKS + "/101", "{}");
        answers(404, "GET", book, BOOKS + "/999", null);
        answers(404, "DELETE", book, BOOKS + "/999", null);
        answers(409, "POST", BOOKS, BOOKS, "{\"litres_id\": 101, \"title\": \"x\"}");
        answers(413, "POST", BOOKS + "/import", BOOKS + "/import", "[" + "0,".repeat(Library.MAX_IMPORT) + "0]");
    }

    @Test
    void onlyChangesNeedTheKey() {
        spec.get("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            if (op.getKey().equals("parameters")) {
                return;
            }
            boolean needsKey = op.getValue().has("security");
            var r = library.call(op.getKey().toUpperCase(), path.getKey().replace("{id}", "101"), null,
                path.getKey().endsWith("import") ? "[]" : "{}");
            assertEquals(needsKey, r.status() == 401, op.getKey() + " " + path.getKey() + " answers " + r.status());
            assertTrue(op.getValue().get("responses").has("401"), "a wrong key is always 401");
        }));
    }

    @Test
    void everyAnswerHasAnExampleAsDescribed() {
        int[] examples = {0};
        spec.get("paths").properties().forEach(path -> path.getValue().properties().forEach(op ->
            op.getValue().path("responses").properties().forEach(answer -> {
                JsonNode json = resolve(answer.getValue()).at("/content/application~1json");
                if (!json.isMissingNode()) {
                    String where = op.getKey() + " " + path.getKey() + " " + answer.getKey();
                    assertTrue(json.has("example"), where + " has no example");
                    matches(json.get("schema"), json.get("example"), where);
                    examples[0]++;
                }
            })));
        assertTrue(examples[0] > 20, "examples: " + examples[0]);
    }

    @Test
    void thePageMayRunOnlyScalarAndItsOwnScript() {
        var r = library.anonymous("/docs");
        assertEquals(4, LibraryApiTest.runsOnlyItsScripts(r));
        assertEquals(1, Pattern.compile("src=\"https://[^\"]+\" integrity=\"sha384-").matcher(r.body()).results().count());
    }

    // ----------------------------------------------------------------------------------------------------------------

    /** Sends the request as the owner and compares the status and the body with the description. */
    private void answers(int status, String method, String path, String url, String body) {
        var r = library.owner(method, url, body);
        String where = method + " " + url;
        assertEquals(status, r.status(), where + ": " + r.body());
        JsonNode described = resolve(spec.get("paths").get(path).get(method.toLowerCase()).get("responses").path(String.valueOf(status)));
        assertFalse(described.isMissingNode(), where + ": " + status + " is not described");
        JsonNode schema = described.at("/content/application~1json/schema");
        assertEquals(schema.isMissingNode(), r.body().isEmpty(), where);
        if (!schema.isMissingNode()) {
            matches(schema, LibraryApiTest.json(r), where);
        }
    }

    /** The part of JSON Schema that openapi.yaml uses for answers; an answer may have only described fields. */
    private void matches(JsonNode reference, JsonNode value, String where) {
        JsonNode schema = resolve(reference);
        String type = switch (value.getNodeType()) {
            case OBJECT -> "object";
            case ARRAY -> "array";
            case STRING -> "string";
            case BOOLEAN -> "boolean";
            case NULL -> "null";
            case NUMBER -> value.isIntegralNumber() ? "integer" : "number";
            default -> "?";
        };
        assertTrue(!schema.has("type") || types(schema).contains(type), where + " is " + value);
        assertTrue(!schema.has("enum") || value.isNull() || enumOf(schema).contains(value.asText()), where + " is " + value);
        if (value.isArray()) {
            value.forEach(item -> matches(schema.get("items"), item, where + "[]"));
        }
        if (value.isObject()) {
            schema.path("required").forEach(name -> assertTrue(value.has(name.asText()), where + " has no " + name));
            value.properties().forEach(field -> {
                JsonNode described = schema.path("properties").path(field.getKey());
                described = described.isMissingNode() ? schema.path("additionalProperties") : described;
                assertFalse(described.isMissingNode(), where + "." + field.getKey() + " is not described");
                matches(described, field.getValue(), where + "." + field.getKey());
            });
        }
    }

    private String example(String path, String method) {
        return spec.get("paths").get(path).get(method).at("/requestBody/content/application~1json/example").toString();
    }

    private JsonNode resolve(JsonNode node) {
        return node.has("$ref") ? spec.at(node.get("$ref").asText().substring(1)) : node;
    }

    private static String error(LibraryApi.Response r) {
        assertEquals(400, r.status(), r.body());
        return LibraryApiTest.json(r).get("error").asText();
    }

    private static Set<String> types(JsonNode schema) {
        return schema.get("type").isArray() ? texts(schema.get("type")) : Set.of(schema.get("type").asText());
    }

    private static Set<String> enumOf(JsonNode schema) {
        return texts(schema.get("enum"));
    }

    private static Set<String> texts(JsonNode list) {
        Set<String> out = new TreeSet<>();
        list.forEach(n -> {
            if (!n.isNull()) {
                out.add(n.asText());
            }
        });
        return out;
    }

    private static Set<String> names(JsonNode object) {
        return new TreeSet<>(namesInOrder(object));
    }

    private static List<String> namesInOrder(JsonNode object) {
        return object.properties().stream().map(Map.Entry::getKey).toList();
    }
}
