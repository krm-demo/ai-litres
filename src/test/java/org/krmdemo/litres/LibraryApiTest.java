package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/** The API from the HTTP request down to DynamoDB Local. All books here are invented or classics, none is the owner's. */
class LibraryApiTest {

    static final String KEY = "correct horse";
    static final String BOOKS = "/api/v1/books";
    static final String MASTER = """
        {"litres_id": 101, "title": "Мастер и Маргарита", "title_alt": "Master and Margarita",
         "authors": ["Михаил Булгаков"], "translators": [], "genres": ["классика"], "series": [],
         "purchased_at": "2020-05-01T10:00:00", "date_written_at": "1940-01-01", "read_percent": 100,
         "is_finished": true, "isbn": null, "art_type": 0, "is_public": true,
         "url": "https://www.litres.ru/book/x/master-101/",
         "download_links": [{"format": "epub", "url": "https://www.litres.ru/download/101.epub"}]}""";
    static final String VOLUME_1 = """
        {"litres_id": 102, "title": "Ёжик <b>в тумане</b>. Том 1", "authors": ["Анна Тестова"],
         "purchased_at": "2021-01-02T03:04:05", "read_percent": 40, "genres": ["сказки"], "series": ["Ёжик"]}""";
    static final String VOLUME_2 = """
        {"litres_id": 103, "title": "Ёжик в тумане. Том 2", "authors": ["Анна Тестова"],
         "purchased_at": "2021-06-02T03:04:05", "read_percent": 0, "genres": ["сказки"], "art_type": 1}""";

    LocalTable table;
    Instant now = Instant.parse("2026-12-21T12:00:00Z");
    LibraryApi api;
    /** The Lambda was called twice today and five times 20 days ago. */
    LambdaCalls calls = () -> new TreeMap<>(Map.of(LocalDate.now(LambdaCalls.ZONE), 2L,
        LocalDate.now(LambdaCalls.ZONE).minusDays(20), 5L));

    @BeforeEach
    void setUp() {
        table = new LocalTable();
        api = new LibraryApi(new Library(table.store, table.reviews, table.authors, () -> now),
            new OwnerKey(HexFormat.of().formatHex(OwnerKey.hash(KEY))), calls);
        assertEquals(3, json(owner("POST", BOOKS + "/import", "[" + MASTER + "," + VOLUME_1 + "," + VOLUME_2 + "]"))
            .get("saved").asInt());
    }

    @AfterEach
    void tearDown() {
        table.close();
    }

    // ---- requests

    LibraryApi.Response call(String method, String url, String authorization, String body) {
        Map<String, String> headers = new HashMap<>();
        headers.put("content-type", "application/json");
        if (authorization != null) {
            headers.put("authorization", authorization);
        }
        String[] parts = url.split("\\?", 2);
        Map<String, String> query = new HashMap<>();
        if (parts.length == 2) {
            for (String p : parts[1].split("&")) {
                query.put(p.split("=")[0], p.split("=")[1]);
            }
        }
        return api.handle(new LibraryApi.Request(method, parts[0], headers, query, body));
    }

    LibraryApi.Response owner(String method, String url, String body) {
        return call(method, url, "Bearer " + KEY, body);
    }

    LibraryApi.Response anonymous(String url) {
        return call("GET", url, null, null);
    }

    LibraryApi.Response withCookie(String path, String cookie) {
        return api.handle(new LibraryApi.Request("GET", path, Map.of("cookie", cookie), Map.of(), null));
    }

    static JsonNode json(LibraryApi.Response r) {
        try {
            return LibraryApi.JSON.readTree(r.body());
        } catch (Exception e) {
            throw new AssertionError(r.body(), e);
        }
    }

    static List<String> ids(LibraryApi.Response r) {
        assertEquals(200, r.status(), r.body());
        List<String> ids = new ArrayList<>();
        json(r).get("books").forEach(b -> ids.add(b.get("id").asText()));
        return ids;
    }

    // ---- reading

    @Test
    void aBookHasEveryFieldAndUnknownOnesAreNull() {
        JsonNode b = json(owner("GET", BOOKS + "/101", null));
        assertEquals("Мастер и Маргарита", b.get("title").asText());
        assertEquals("finished", b.get("status").asText());
        assertEquals("ebook", b.get("format").asText());
        assertEquals("litres", b.get("source").asText());
        assertTrue(b.get("isbn").isNull());
        assertTrue(b.get("finished_on").isNull());
        assertEquals("epub", b.get("download_links").get(0).get("format").asText());
        assertEquals("audiobook", json(owner("GET", BOOKS + "/103", null)).get("format").asText());
    }

    @Test
    void searchFindsRussianEnglishAndMisspelledTitles() {
        for (String title : List.of("мастер и маргарита", "Master and Margarita")) {
            var r = owner("GET", BOOKS + "/search?title=" + title, null);
            assertEquals(List.of("101"), ids(r));
            assertEquals("exact", json(r).get("match").asText());
        }
        var typo = owner("GET", BOOKS + "/search?title=Мастер и Маргорита&author=Булгаков", null);
        assertEquals(List.of("101"), ids(typo));
        assertEquals("similar", json(typo).get("match").asText());
    }

    @Test
    void severalMatchesAreAllReturnedAndNoneIsANormalAnswer() {
        assertEquals(List.of("103", "102"), ids(owner("GET", BOOKS + "?author=Тестова", null)));
        assertEquals(List.of("103"), ids(owner("GET", BOOKS + "/search?title=ежик том 2", null)));
        var none = owner("GET", BOOKS + "/search?title=Ничего", null);
        assertEquals(List.of(), ids(none));
        assertEquals("none", json(none).get("match").asText());
    }

    @Test
    void listFiltersAndPages() {
        assertEquals(List.of("103", "102", "101"), ids(owner("GET", BOOKS, null)));
        assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?limit=1&offset=1", null)));
        assertEquals(List.of("103", "102"), ids(owner("GET", BOOKS + "?year=2021", null)));
        assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?status=reading", null)));
        assertEquals(List.of("101"), ids(owner("GET", BOOKS + "?genre=классика", null)));
        assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?series=ежик", null)));
        for (String wrong : List.of("?limit=0", "?limit=201", "?offset=-1", "?year=x", "?status=lost", "?colour=red", "?q=!!")) {
            assertEquals(400, owner("GET", BOOKS + wrong, null).status(), wrong);
        }
    }

    @Test
    void stats() {
        JsonNode s = json(owner("GET", "/api/v1/stats?year=2021", null));
        assertEquals(2, s.get("total").asInt());
        assertEquals(2, s.get("top_authors").get("Анна Тестова").asInt());
        assertEquals(1, s.get("by_status").get("reading").asInt());
        assertEquals(3, json(owner("GET", "/api/v1/stats", null)).get("total").asInt());
    }

    // ---- the context of a book

    /** What the book describes, in the form of scripts/details.sh. */
    static final String DETAILS = """
        [{"litres_id": 101, "title": "Мастер и Маргарита", "rating_avg": 4.8, "rating_count": 5000,
          "gist": "Дьявол навещает Москву", "review_ru": "Роман о визите дьявола.", "index_basis": "text_names",
          "places": [{"id": "moscow", "names": ["Москва", "Moscow"], "kind": "city", "within": ["Россия", "Russia"], "role": "main"},
                     {"id": "yershalaim", "names": ["Ершалаим", "Jerusalem"], "role": "episode"}],
          "periods": [{"from": 1929, "to": 1937, "approximate": true}, {"from": 30, "to": 33}],
          "people": [{"name": "Воланд", "kind": "fictional", "role": "main"}],
          "keywords": [{"text": "бал у Сатаны", "en": "Satan's ball", "kind": "event"}],
          "description": "Текст издателя про примус"},
         {"litres_id": 102, "title": "Ёжик <b>в тумане</b>. Том 1", "rating_avg": 5, "rating_count": 1,
          "places": [{"id": "crimea", "names": ["Крым", "Crimea"], "within": ["Россия", "Russia"], "role": "main"},
                     {"id": "alma", "names": ["Альма", "Alma"], "kind": "river", "role": "episode"},
                     {"id": "danube", "names": ["Дунай", "Danube"], "kind": "river", "role": "mentioned"}],
          "events": [{"id": "sevastopol-1941", "names": ["Оборона Севастополя", "Siege of Sevastopol"], "kind": "battle",
                      "from": 1941, "to": 1942, "within": ["Вторая мировая война", "World War II"], "role": "main"},
                     {"id": "crimean-war", "names": ["Крымская война", "Crimean War"], "role": "mentioned"}],
          "periods": [{"from": 1941, "to": 1944}]},
         {"litres_id": 103, "title": "Ёжик в тумане. Том 2", "rating_avg": 3, "rating_count": 10}]""";

    void describeBooks() {
        assertEquals(3, json(owner("POST", BOOKS + "/import", DETAILS)).get("saved").asInt());
    }

    @Test
    void theContextSearchKnowsPlacesTimesPeopleAndEvents() {
        describeBooks();
        for (String q : List.of("воланд", "в Москве", "moscow", "ершалаим 1 век", "булгаков 1930-е", "балу сатаны", "Satan ball",
            "Россия 1935", "дьявол", "москв", "книга про Москву", "XX век Москва")) {
            assertEquals(List.of("101"), ids(owner("GET", BOOKS + "?q=" + q, null)), q);
        }
        for (String q : List.of("Крым 1941-1945", "крыму 1942", "20th century crimea", "Крым 1940s")) {
            assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?q=" + q, null)), q);
        }
        assertEquals(List.of(), ids(owner("GET", BOOKS + "?q=Крым 1812", null)));
        assertEquals(2, ids(owner("GET", BOOKS + "?q=Россия", null)).size());
        assertEquals("similar", json(owner("GET", BOOKS + "?q=Валанд", null)).get("match").asText());
        assertEquals(List.of("103"), ids(owner("GET", BOOKS + "?q=ежик 2", null)), "a volume is not a year");
    }

    @Test
    void aLongDescriptionFindsTheBooksThatHaveMostOfIt() {
        describeBooks();
        for (String q : List.of("Воланд со своей свитой гуляет в Москве", "which book is about Woland or Воланд in Moscow please",
            "дьявол Москва подводная лодка")) {
            var r = owner("GET", BOOKS + "?q=" + q, null);
            assertEquals(List.of("101"), ids(r), q);
            assertEquals("partial", json(r).get("match").asText(), q);
        }
        assertTrue(owner("GET", "/?q=дьявол Москва подводная лодка", null).body().contains("These have most of them"));
        var all = owner("GET", BOOKS + "?q=какие книги есть про Воланда", null);
        assertEquals("exact", json(all).get("match").asText(), "words of asking are no part of the description");
        var typo = owner("GET", BOOKS + "?q=Валанд Москва дьявол", null);
        assertEquals(List.of("101"), ids(typo));
        assertEquals("similar", json(typo).get("match").asText());
        assertEquals(List.of(), ids(owner("GET", BOOKS + "?q=Воланд космический корабль", null)), "one word is not enough");
        assertEquals("none", json(anonymous(BOOKS + "?q=Севастополь ежик туман")).get("match").asText(), "hidden from a visitor");
        assertEquals(List.of(), ids(owner("GET", BOOKS + "?q=дьявол Москва подводная лодка&place=Крым", null)));
    }

    @Test
    void theWordsOfTheReadersAndTheRiverAreFound() {
        describeBooks();
        owner("PATCH", BOOKS + "/103", "{\"people\": [{\"name\": \"Альма\"}], \"reader_words\": [\"лошадку\", \"тумане\"]}");
        assertEquals(List.of("103"), ids(owner("GET", BOOKS + "?q=лошадка", null)));
        assertFalse(json(owner("GET", BOOKS, null)).get("books").get(0).has("reader_words"));
        assertEquals(Set.of("102", "103"), Set.copyOf(ids(owner("GET", BOOKS + "?q=Альма", null))));
        assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?q=на реке Альме", null)), "the river, not a person of that name");
    }

    @Test
    void placesAndYearsAreFiltersToo() {
        describeBooks();
        assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?place=Крым", null)));
        assertEquals(List.of("102", "101"), ids(owner("GET", BOOKS + "?place=Russia", null)));
        assertEquals(List.of("101"), ids(owner("GET", BOOKS + "?epoch_to=1940", null)));
        assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?epoch_from=1940&epoch_to=1941", null)));
        assertEquals(List.of("101"), ids(owner("GET", BOOKS + "?written_from=1940&written_to=1940", null)));
        assertEquals(List.of(), ids(owner("GET", BOOKS + "?written_from=1941", null)), "an unknown year is no match");
        assertEquals(List.of("103"), ids(owner("GET", BOOKS + "?format=audiobook", null)));
        // Five stars from one reader are less than 4.8 from five thousand.
        assertEquals(List.of("101", "102", "103"), ids(owner("GET", BOOKS + "?sort=rating", null)));
        assertEquals(400, owner("GET", BOOKS + "?sort=price", null).status());
    }

    @Test
    void riversAndHistoricalEventsAreFoundAndShown() {
        describeBooks();
        for (String q : List.of("place=Дунай", "place=alma", "q=Дуная", "event=Севастополь", "event=world war ii", "q=вторая мировая",
            "q=siege of sevastopol", "q=Крымская война Альма")) {
            assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?" + q, null)), q);
        }
        assertEquals(List.of(), ids(owner("GET", BOOKS + "?event=Полтавская битва", null)));
        assertEquals(1, json(owner("GET", "/api/v1/suggestions", null)).get("events").get("Оборона Севастополя").asInt());
        String page = owner("GET", "/books/102", null).body();
        assertTrue(page.contains("<th>Rivers</th>") && page.contains(">Альма</a>"), page);
        assertTrue(page.contains("<th>Events</th>") && page.contains("title=\"1941–1942\""), page);
        assertFalse(page.contains("Дунай") || page.contains("Крымская война") || page.contains("<th>Mountains</th>"),
            "what is only mentioned is for the search");
        assertTrue(owner("GET", "/?event=Оборона Севастополя", null).body().contains("class=\"event\""));
        assertEquals(400, owner("PATCH", BOOKS + "/102", "{\"events\": [{\"names\": [\"x\"]}]}").status());
    }

    @Test
    void aYearBeforeOurEraIsKeptFoundAndShown() {
        owner("POST", BOOKS + "/import", """
            [{"litres_id": 104, "title": "Записки", "date_written_at": "-0050-01-01", "is_public": true}]""");
        assertEquals("-0050-01-01", json(anonymous(BOOKS + "/104")).get("date_written_at").asText());
        assertEquals(1, json(anonymous(BOOKS + "?written_from=-60&written_to=-40")).get("total").asInt());
        assertEquals(1, json(anonymous(BOOKS + "?written_from=1900")).get("total").asInt());
        assertTrue(anonymous("/books/104").body().contains("<td>50 BCE</td>"));
        assertTrue(anonymous("/?title=Записки").body().contains(" · 50 BCE"));
        assertTrue(anonymous("/books/101").body().contains("<td>1940-01-01</td>"));
    }

    @Test
    void aListLeavesOutTheLongFieldsAndOnlyTheOwnerSeesThePublishersText() {
        describeBooks();
        assertFalse(json(owner("GET", BOOKS, null)).get("books").get(2).has("review_ru"));
        assertEquals("Роман о визите дьявола.", json(anonymous(BOOKS + "/101")).get("review_ru").asText());
        assertTrue(owner("GET", BOOKS + "/101", null).body().contains("примус"));
        assertFalse(anonymous(BOOKS + "/101").body().contains("примус"));
        assertTrue(anonymous("/books/101").body().contains("не читала книгу целиком"));
    }

    @Test
    void wrongDetailsAreRefused() {
        for (String wrong : List.of("\"rating_avg\": 6", "\"my_rating\": 0", "\"index_basis\": \"guess\"",
            "\"places\": [{\"id\": \"x\"}]", "\"periods\": [{\"from\": \"1941\", \"to\": 1942}]",
            "\"people\": [{\"name\": \"x\", \"age\": 5}]", "\"keywords\": [\"x\"]")) {
            assertEquals(400, owner("PATCH", BOOKS + "/101", "{" + wrong + "}").status(), wrong);
        }
    }

    @Test
    void suggestionsAreKeptByTheBrowserAndHideWhatIsHidden() {
        describeBooks();
        var all = owner("GET", "/api/v1/suggestions", null);
        assertEquals(1, json(all).get("places").get("Крым").asInt());
        assertEquals(3, json(all).get("books").size());
        var some = anonymous("/api/v1/suggestions");
        assertEquals(1, json(some).get("books").size());
        assertFalse(some.body().contains("Крым") || some.body().contains("Тестова"));

        String tag = some.headers().get("etag");
        assertEquals(304, suggestions(tag).status());
        assertEquals(200, suggestions(all.headers().get("etag")).status(), "signed out, the list is another one");
        owner("PATCH", BOOKS + "/101", "{\"status\": \"reading\"}");
        assertEquals(200, suggestions(tag).status());
    }

    LibraryApi.Response suggestions(String tag) {
        return api.handle(new LibraryApi.Request("GET", "/api/v1/suggestions", Map.of("if-none-match", tag), Map.of(), null));
    }

    // ---- changing

    @Test
    void createReadChangeDelete() {
        var created = owner("POST", BOOKS, "{\"title\": \"Paper book\", \"format\": \"paper\", \"source\": \"shop\"}");
        assertEquals(201, created.status(), created.body());
        String at = created.headers().get("location");
        assertEquals("unread", json(owner("GET", at, null)).get("status").asText());

        var changed = owner("PATCH", at, "{\"status\": \"finished\", \"finished_on\": \"2026-12-20\", \"source\": null}");
        assertEquals("2026-12-20", json(changed).get("finished_on").asText());
        assertEquals("Paper book", json(changed).get("title").asText());
        assertTrue(json(changed).get("source").isNull());
        assertEquals(2, ids(owner("GET", BOOKS + "?status=finished", null)).size(), "the change is seen at once");

        assertEquals(204, owner("DELETE", at, null).status());
        assertEquals(404, owner("GET", at, null).status());
        assertEquals(404, owner("DELETE", at, null).status());
        assertEquals(404, owner("PATCH", at, "{\"title\": \"x\"}").status());
        assertEquals(3, ids(owner("GET", BOOKS, null)).size(), "a change of a missing book adds nothing");
    }

    @Test
    void aTakenIdIsAConflict() {
        assertEquals(409, owner("POST", BOOKS, "{\"litres_id\": 101, \"title\": \"Other\"}").status());
        assertEquals("Мастер и Маргарита", json(owner("GET", BOOKS + "/101", null)).get("title").asText());
    }

    @Test
    void aSecondImportKeepsWhatTheOwnerRecorded() {
        owner("PATCH", BOOKS + "/102", "{\"status\": \"abandoned\", \"title_alt\": \"Hedgehog\"}");
        owner("POST", BOOKS + "/import", "[" + VOLUME_1.replace("40", "55") + "]");
        JsonNode b = json(owner("GET", BOOKS + "/102", null));
        assertEquals(55, b.get("read_percent").asInt());
        assertEquals("abandoned", b.get("status").asText());
        assertEquals("Hedgehog", b.get("title_alt").asText());
    }

    @Test
    void aBookIsRecommendedUntilTheOwnerSaysNoAndNobodyElseSeesIt() {
        assertTrue(json(owner("GET", BOOKS + "/101", null)).get("recommended").asBoolean());
        assertFalse(json(owner("PATCH", BOOKS + "/101", "{\"recommended\": false}")).get("recommended").asBoolean());
        owner("POST", BOOKS + "/import", "[" + MASTER + "]");
        assertFalse(json(owner("GET", BOOKS + "/101", null)).get("recommended").asBoolean());
        for (String url : List.of("/books/101", "/", BOOKS, BOOKS + "/101", "/api/v1/suggestions")) {
            assertFalse(anonymous(url).body().contains("recommended"), url);
        }
        assertEquals(400, owner("PATCH", BOOKS + "/101", "{\"recommended\": \"no\"}").status());
    }

    @Test
    void aSentBookIsRememberedThroughImportsAndOnlyTheOwnerSeesIt() {
        String sent = """
            [{"litres_id": 101, "title": "Мастер и Маргарита",
              "sent": [{"to": "grandma", "date": "2020-06-01", "by": "email"}, {"to": "grandma", "date": "2021-07-14"}]}]""";
        assertEquals(1, json(owner("POST", BOOKS + "/import", sent)).get("saved").asInt());
        owner("POST", BOOKS + "/import", "[" + MASTER + "]");
        JsonNode marks = json(owner("GET", BOOKS + "/101", null)).get("sent");
        assertEquals(List.of("2020-06-01", "2021-07-14"), marks.findValuesAsText("date"));
        assertTrue(owner("GET", "/books/101", null).body().contains("2020-06-01 to grandma by email"));
        assertTrue(json(owner("GET", BOOKS + "/102", null)).get("sent").isNull());

        // The book is public, the marks are not: neither in the book, nor in a list, nor in a search.
        assertFalse(json(anonymous(BOOKS + "/101")).has("sent"));
        assertFalse(json(anonymous(BOOKS)).get("books").get(0).has("sent"));
        for (String url : List.of("/books/101", "/", BOOKS, BOOKS + "/101", "/api/v1/suggestions")) {
            assertFalse(anonymous(url).body().contains("grandma"), url);
        }
        assertEquals("none", json(anonymous(BOOKS + "?q=grandma")).get("match").asText());
        for (String wrong : List.of("[{\"to\": \"grandma\"}]", "[{\"to\": \"grandma\", \"date\": \"yesterday\"}]", "true")) {
            assertEquals(400, owner("PATCH", BOOKS + "/101", "{\"sent\": " + wrong + "}").status(), wrong);
        }
    }

    @Test
    void theOwnersReviewFollowsTheOneOfTheModelAndItsStarsAreForEverybody() {
        describeBooks();
        owner("PATCH", BOOKS + "/102", "{\"my_rating\": 2}");
        assertFalse(owner("GET", "/books/101", null).body().contains("My review"));
        String mine = """
            [{"litres_id": 101, "title": "Мастер и Маргарита", "my_rating": 4,
              "my_review": "Кот <i>лучше</i> всех,\\nтрамвай страшнее", "my_reviewed_at": "2020-06-15T09:30:00"}]""";
        assertEquals(1, json(owner("POST", BOOKS + "/import", mine)).get("saved").asInt());
        owner("POST", BOOKS + "/import", "[" + MASTER + "]");
        assertEquals("2020-06-15T09:30:00", json(owner("GET", BOOKS + "/101", null)).get("my_reviewed_at").asText());

        String page = owner("GET", "/books/101", null).body();
        assertTrue(page.contains("Кот &lt;i&gt;лучше&lt;/i&gt; всех,\nтрамвай страшнее"), page);
        assertTrue(page.contains("My rating: 4 of 5") && page.contains("Written on litres on 2020-06-15"), page);
        assertTrue(page.indexOf("My review") > page.indexOf("<h2>Рецензия</h2>"), page);
        assertFalse(page.contains("your own rating"), "the stars are beside the review");
        String list = owner("GET", "/", null).body();
        assertTrue(list.contains("My review") && list.contains("My rating") && list.contains("4 of 5"), list);

        for (String url : List.of("/", BOOKS, BOOKS + "/101", "/api/v1/suggestions")) {
            assertFalse(anonymous(url).body().contains("My rating"), url);
        }
        String visitor = anonymous("/books/101").body();
        assertTrue(visitor.contains("трамвай страшнее") && visitor.contains("My rating: 4 of 5"), visitor);
        assertTrue(anonymous("/").body().contains("My review"));
        assertEquals(4, json(anonymous(BOOKS + "/101")).get("my_rating").asInt());
        assertEquals(4, json(anonymous(BOOKS)).get("books").get(0).get("my_rating").asInt());

        // The stars of a public book without a review stay the owner's.
        owner("PATCH", BOOKS + "/102", "{\"is_public\": true}");
        assertFalse(json(anonymous(BOOKS + "/102")).has("my_rating"));
        assertFalse(json(anonymous(BOOKS + "?title=Ёжик")).get("books").get(0).has("my_rating"));
        assertFalse(anonymous("/").body().contains("My rating"));
    }

    @Test
    void theReviewsOfTheReadersAreFoldedAndComePageByPage() {
        assertFalse(anonymous("/books/101").body().contains("Reviews by readers"));
        List<String> many = new ArrayList<>();
        many.add("{\"reader\": 7, \"written\": 12, \"per_day\": 1, \"stars\": 4, \"date\": \"2020-02-03\", \"source\": \"litres\", \"text\": \"<b>Кот</b> хорош\"}");
        many.add("{\"source\": \"livelib\", \"text\": \"" + "длинно ".repeat(200) + "конец\"}");
        for (int i = 0; i < Library.REVIEWS; i++) {
            many.add("{\"reader\": 8, \"written\": 1, \"per_day\": 9, \"stars\": 5, \"text\": \"Супер " + i + "\"}");
        }
        String reviews = "[{\"id\": \"101\", \"reviews\": [" + String.join(",", many) + "]}, {\"id\": \"102\", \"reviews\": [{\"text\": \"тайна\"}]},"
            + "{\"id\": \"103\", \"reviews\": [{\"text\": \"x\", \"name\": \"Somebody\"}]}]";
        assertEquals(401, call("POST", "/api/v1/reviews/import", null, reviews).status());
        JsonNode saved = json(owner("POST", "/api/v1/reviews/import", reviews));
        assertEquals(2, saved.get("saved").asInt());
        assertEquals("103", saved.get("rejected").get(0).get("id").asText(), "a name is refused");

        JsonNode first = json(anonymous(BOOKS + "/101/reviews"));
        assertEquals(52, first.get("total").asInt());
        assertEquals("{\"5\":50,\"4\":1,\"3\":0,\"2\":0,\"1\":0}", first.get("stars").toString());
        assertEquals(2, first.get("pages").asInt());
        assertEquals(Library.REVIEWS, first.get("reviews").size());
        assertEquals(2, json(anonymous(BOOKS + "/101/reviews?page=2")).get("reviews").size());
        assertEquals(404, anonymous(BOOKS + "/102/reviews").status(), "the book is hidden");
        assertFalse(anonymous("/books/102").body().contains("тайна"));

        assertTrue(anonymous("/books/101").body().contains("Show 52 reviews") && anonymous("/books/101").body().contains("Reader 7"));
        String page = withCookie("/books/101", "lang=ru").body();
        assertTrue(page.contains("Показать 52 отзыва") && page.contains("<details>"), page);
        assertTrue(page.contains("Читатель 7") && page.contains("12 отзывов на книги этой библиотеки"), page);
        assertTrue(page.contains("&lt;b&gt;Кот&lt;/b&gt; хорош") && page.contains("Читатель LiveLib"), page);
        assertTrue(page.contains("9 отзывов за день") && page.contains("class=\"hasty\""), page);
        assertTrue(page.contains("/books/101?reviews=2#reviews") && !page.contains("Супер 49"), page);
        String second = anonymous("/books/101?reviews=2").body();
        assertTrue(second.contains("<details open=\"open\">") && second.contains("Супер 49"), second);
        assertEquals(404, anonymous("/books/101?reviews=3").status());

        // Another import replaces all pages, and a deleted book takes its reviews along.
        owner("POST", "/api/v1/reviews/import", "[{\"id\": \"101\", \"reviews\": [{\"text\": \"Один\"}]}]");
        assertEquals(404, anonymous(BOOKS + "/101/reviews?page=2").status());
        owner("DELETE", BOOKS + "/101", null);
        owner("POST", BOOKS + "/import", "[" + MASTER + "]");
        assertEquals(0, json(anonymous(BOOKS + "/101/reviews")).get("total").asInt());
    }

    @Test
    void anAuthorComesAfterTheBookAndHasAPageOfTheirOwn() {
        String authors = """
            [{"id": "mikhail-bulgakov", "name": "Михаил Булгаков", "name_en": "Mikhail Bulgakov", "names": ["Михаил Булгаков", "М. Булгаков"],
              "born": 1891, "died": 1940, "about_ru": "Врач <i>и</i> драматург.", "about_en": "A doctor and playwright.",
              "photo": {"path": "/pictures/authors/mikhail-bulgakov/0123456789ab", "widths": [160, 300], "width": 300, "height": 400},
              "photo_by": "<b>Someone</b>", "photo_license": "CC BY 4.0", "photo_license_url": "https://creativecommons.org/licenses/by/4.0/",
              "photo_source": "https://commons.wikimedia.org/wiki/File:X.jpg", "photo_cropped": true,
              "wikipedia_ru": "https://ru.wikipedia.org/wiki/Булгаков", "sources": ["wikipedia"]},
             {"id": "anna-testova", "name": "Анна Тестова", "names": ["Анна Тестова"], "about_ru": "Тайна."},
             {"id": "namesake", "name": "Анна", "names": ["Анна Тестова"]}, {"id": "x", "name": "x"},
             {"id": "y", "name": "y", "names": ["y"], "colour": "red"}]""";
        assertEquals(401, call("POST", "/api/v1/authors/import", null, authors).status());
        JsonNode saved = json(owner("POST", "/api/v1/authors/import", authors));
        assertEquals(2, saved.get("saved").asInt(), saved.toString());
        assertEquals("the name Анна Тестова belongs to the author anna-testova", saved.get("rejected").get(0).get("error").asText());
        assertEquals(3, saved.get("rejected").size());

        String page = withCookie("/books/101", "lang=ru").body();
        assertTrue(page.contains("Врач &lt;i&gt;и&lt;/i&gt; драматург.") && page.contains("1891–1940"), page);
        assertTrue(page.contains("Статья в Википедии") && page.contains("<div lang=\"en\" hidden=\"hidden\">"), page);
        assertTrue(page.contains("src=\"/pictures/authors/mikhail-bulgakov/0123456789ab-300.webp\""), page);
        assertTrue(page.contains(": &lt;b&gt;Someone&lt;/b&gt;, <a") && page.contains(">CC BY 4.0</a>, обрезано"), page);
        assertTrue(page.contains("<a href=\"/authors/mikhail-bulgakov\">Михаил Булгаков</a>"), page);
        assertTrue(page.indexOf("драматург") > page.indexOf("Мастер и Маргарита"));
        assertTrue(anonymous("/authors/mikhail-bulgakov").body().contains("Article in the Russian Wikipedia"));
        assertTrue(anonymous("/authors/mikhail-bulgakov").body().contains("href=\"/books/101\""));
        assertEquals(1, json(anonymous("/api/v1/authors/mikhail-bulgakov")).get("books").asInt());

        // All books of the other author are hidden: visitors do not learn that the author is here.
        assertEquals(1, json(anonymous("/api/v1/authors")).get("total").asInt());
        assertEquals(2, json(owner("GET", "/api/v1/authors", null)).get("total").asInt());
        assertEquals(404, anonymous("/authors/anna-testova").status());
        assertEquals(404, anonymous("/api/v1/authors/anna-testova").status());
        assertTrue(owner("GET", "/authors/anna-testova", null).body().contains("2 books in this library"));

        // An import replaces the whole author.
        owner("POST", "/api/v1/authors/import", "[{\"id\": \"mikhail-bulgakov\", \"name\": \"Булгаков\", \"names\": [\"Михаил Булгаков\"]}]");
        assertTrue(json(anonymous("/api/v1/authors/mikhail-bulgakov")).get("born").isNull());
        assertFalse(anonymous("/books/101").body().contains("class=\"author\""), "nothing to tell");
        assertEquals(401, call("DELETE", "/api/v1/authors/mikhail-bulgakov", null, null).status());
        assertEquals(204, owner("DELETE", "/api/v1/authors/mikhail-bulgakov", null).status());
        assertEquals(404, anonymous("/authors/mikhail-bulgakov").status());
    }

    @Test
    void importReportsWrongBooksAndSavesTheOthers() {
        JsonNode r = json(owner("POST", BOOKS + "/import",
            "[{\"litres_id\": 7, \"title\": \"Good\"}, {\"litres_id\": 8}, {\"title\": \"No id\"}, 5, {\"litres_id\": 7, \"title\": \"Twice\"}]"));
        assertEquals(1, r.get("saved").asInt());
        assertEquals(List.of("1", "2", "3", "4"), r.get("rejected").findValuesAsText("index"));
        assertEquals("Good", json(owner("GET", BOOKS + "/7", null)).get("title").asText());
    }

    @Test
    void wrongBodiesAreRefused() {
        assertEquals(400, owner("POST", BOOKS, "{").status());
        assertEquals(400, owner("POST", BOOKS, "[]").status());
        assertEquals(400, owner("POST", BOOKS, null).status());
        assertEquals(400, owner("PATCH", BOOKS + "/101", "{}").status());
        assertEquals(400, owner("PATCH", BOOKS + "/101", "{\"id\": \"5\"}").status());
        assertEquals(400, owner("PATCH", BOOKS + "/101", "{\"title\": null}").status());
        assertEquals(405, owner("PUT", BOOKS + "/101", "{}").status());
        assertEquals(415, api.handle(new LibraryApi.Request("POST", BOOKS,
            Map.of("authorization", "Bearer " + KEY, "content-type", "text/plain"), Map.of(), "{}")).status());
    }

    // ---- privacy

    @Test
    void anonymousCallersSeeOnlyPublicBooks() {
        var r = anonymous(BOOKS);
        assertEquals(List.of("101"), ids(r));
        assertEquals(1, json(r).get("total").asInt());
        assertFalse(r.body().contains("download_links") || r.body().contains("is_public"));
        assertEquals(1, json(anonymous("/api/v1/stats")).get("total").asInt());
        assertFalse(anonymous("/").body().contains("Тестова"));
        assertFalse(anonymous("/stats").body().contains("Тестова"));
        assertFalse(anonymous("/books/101").body().contains("download/101"));
    }

    @Test
    void visitorsDoNotSeePurchasesReadingAndOwnRatings() {
        for (String url : List.of(BOOKS, BOOKS + "/101", BOOKS + "?q=Мастер")) {
            String body = anonymous(url).body();
            assertTrue(body.contains("litres.ru"), url);
            Library.OWNER_ONLY.forEach(f -> assertFalse(body.contains('"' + f + '"'), url + " " + f));
        }
        for (String url : List.of(BOOKS + "?year=2021", BOOKS + "?status=unread",
            "/api/v1/stats?year=2021", "/?year=2021")) {
            assertEquals(401, anonymous(url).status(), url);
        }
        assertFalse(json(anonymous("/api/v1/stats")).has("by_status"));
        assertFalse(json(anonymous("/api/v1/stats")).has("by_purchase_year"));
        String page = anonymous("/books/101").body();
        assertTrue(page.contains("Open on litres"));
        assertFalse(page.contains("Bought") || page.contains("Status"));
        assertFalse(anonymous("/stats").body().contains("Bought by year"));
        assertFalse(anonymous("/").body().contains("name=\"status\""));
    }

    @Test
    void visitorsGetTheNewestPurchasesFirstWithoutTheDates() {
        // The best rated book is the oldest purchase; a book without a date comes last.
        owner("POST", BOOKS + "/import", """
            [{"litres_id": 104, "title": "Без даты", "is_public": true}]""");
        for (String id : List.of("101", "102", "103")) {
            owner("PATCH", BOOKS + "/" + id, "{\"is_public\": true, \"rating_count\": 5000, \"rating_avg\": "
                + (id.equals("101") ? 4.9 : 4.1) + "}");
        }
        for (String url : List.of(BOOKS, BOOKS + "?sort=bought")) {
            var r = anonymous(url);
            assertEquals(List.of("103", "102", "101", "104"), ids(r), url);
            assertFalse(r.body().contains("purchased_at") || r.body().contains("2021-06"), url);
        }
        assertEquals("101", ids(anonymous(BOOKS + "?sort=rating")).getFirst());
        String page = anonymous("/").body();
        assertTrue(page.indexOf("Том 2") < page.indexOf("Том 1"), page);
        assertFalse(page.contains("2021-06"), page);
    }

    @Test
    void aHiddenBookLooksLikeAMissingOne() {
        var hidden = anonymous(BOOKS + "/102");
        var missing = anonymous(BOOKS + "/999");
        assertEquals(404, hidden.status());
        assertEquals(missing.body().replace("999", "102"), hidden.body());
        assertEquals(missing.headers(), hidden.headers());
        assertEquals(404, anonymous("/books/102").status());
    }

    @Test
    void onlyTheOwnerChangesTheLibrary() {
        assertEquals(401, call("POST", BOOKS, null, "{\"title\": \"x\"}").status());
        assertEquals(401, call("POST", BOOKS + "/import", null, "[]").status());
        // the same answer whether the book exists or not
        assertEquals(401, call("PATCH", BOOKS + "/102", null, "{\"is_public\": true}").status());
        assertEquals(401, call("DELETE", BOOKS + "/102", null, null).status());
        assertEquals(401, call("DELETE", BOOKS + "/999", null, null).status());
        assertEquals(401, call("GET", BOOKS, "Bearer wrong", null).status());
        assertEquals(200, owner("GET", BOOKS + "/102", null).status());
    }

    @Test
    void withoutAConfiguredKeyNobodyIsTheOwner() {
        api = new LibraryApi(new Library(table.store, table.reviews, table.authors, () -> now), new OwnerKey(""), calls);
        assertEquals(401, call("GET", BOOKS, "Bearer ", null).status());
        assertEquals(401, owner("DELETE", BOOKS + "/101", null).status());
        assertEquals(List.of("101"), ids(anonymous(BOOKS)));
    }

    // ---- pages

    @Test
    void pagesShowTheLibraryAndEscapeTitles() {
        String list = call("GET", "/", "Bearer " + KEY, null).body();
        assertTrue(list.contains("Мастер и Маргарита"), list);
        assertTrue(list.contains("Ёжик &lt;b&gt;в тумане"), list);
        assertFalse(list.contains("<b>в тумане"));
        String book = call("GET", "/books/101", "Bearer " + KEY, null).body();
        assertTrue(book.contains("2020-05-01 10:00:00"), book);
        assertTrue(book.contains("https://www.litres.ru/download/101.epub"));
        assertTrue(call("GET", "/stats", "Bearer " + KEY, null).body().contains("href=\"/?status=reading\""));
        assertTrue(call("GET", "/stats?year=2021", "Bearer " + KEY, null).body().contains("href=\"/?status=reading&amp;year=2021\""));
        assertTrue(call("GET", "/?q=Маргорита", "Bearer " + KEY, null).body().contains("These are similar"));
    }

    @Test
    void aCoverIsShownInTheWidthThatFits() {
        String cover = "{\"path\": \"/pictures/covers/101/0123456789ab\", \"widths\": [160, 320, 600], \"width\": 600, \"height\": 920}";
        assertFalse(anonymous("/books/101").body().contains("class=\"cover\""));
        assertEquals(200, owner("PATCH", BOOKS + "/101", "{\"cover\": " + cover + "}").status());
        assertEquals(json(anonymous(BOOKS + "/101")).get("cover"), json(anonymous(BOOKS)).get("books").get(0).get("cover"));
        assertEquals(920, json(anonymous(BOOKS + "/101")).get("cover").get("height").asInt());
        for (String page : List.of("/", "/books/101")) {
            String html = anonymous(page).body();
            assertTrue(html.contains("srcset=\"/pictures/covers/101/0123456789ab-160.webp 160w, /pictures/covers/101/0123456789ab-320.webp 320w,"
                + " /pictures/covers/101/0123456789ab-600.webp 600w\""), html);
            assertTrue(html.contains("width=\"600\" height=\"920\""), html);
        }
        assertTrue(anonymous("/").body().contains(" src=\"/pictures/covers/101/0123456789ab-160.webp\""));
        assertTrue(anonymous("/books/101").body().contains("href=\"/pictures/covers/101/0123456789ab-600.webp\""), "the widest there is");

        // An import without a cover keeps it.
        owner("POST", BOOKS + "/import", "[" + MASTER + "]");
        assertFalse(json(anonymous(BOOKS + "/101")).get("cover").isNull());
        for (String wrong : List.of("\"x\"", "{}", cover.replace("/pictures", "https://example.com/pictures"), cover.replace("covers/101", ".."),
            cover.replace("[160, 320, 600]", "[]"), cover.replace("[160", "[0"), cover.replace("920", "-1"))) {
            assertEquals(400, owner("PATCH", BOOKS + "/101", "{\"cover\": " + wrong + "}").status(), wrong);
        }
        assertEquals(200, owner("PATCH", BOOKS + "/101", "{\"cover\": null}").status());
        assertFalse(anonymous("/").body().contains("class=\"cover\""));
    }

    @Test
    void theStartPageShowsTheNewestPurchasesAndRunsOnlyItsOwnScript() {
        describeBooks();
        var r = owner("GET", "/", null);
        assertTrue(r.body().contains("Newest in my library"), r.body());
        assertTrue(r.body().indexOf("Том 1") < r.body().indexOf("Мастер и Маргарита"), "the newest purchase first");
        String rated = owner("GET", "/?sort=rating", null).body();
        assertTrue(rated.contains("Best rated books"), rated);
        assertTrue(rated.indexOf("Мастер и Маргарита") < rated.indexOf("Том 1"), "the best rated first");
        assertTrue(r.body().contains("≈ 1929–1937") && r.body().contains("★ 4.80"), r.body());
        assertEquals(4, runsOnlyItsScripts(r));
        // A form sends its empty fields too.
        assertTrue(owner("GET", "/?q=воланд&year= &sort= ", null).body().contains("Found in: character"));
        assertTrue(anonymous("/?q=Крым").body().contains("No book matches"));
        assertTrue(anonymous("/icon.svg").body().startsWith("<svg"));
    }

    /** The Content-Security-Policy names exactly the scripts of the page; answers how many they are. */
    static int runsOnlyItsScripts(LibraryApi.Response r) {
        Set<String> sources = new TreeSet<>();
        Pattern.compile("<script(?: src=\"([^\"]+)\"[^>]*)?>(.*?)</script>", Pattern.DOTALL).matcher(r.body()).results()
            .forEach(m -> sources.add(m.group(1) != null ? m.group(1)
                : "'sha256-" + Base64.getEncoder().encodeToString(OwnerKey.hash(m.group(2))) + "'"));
        String policy = r.headers().get("content-security-policy");
        assertEquals(sources, new TreeSet<>(List.of(policy.replaceFirst(".*script-src ", "").split(" "))), policy);
        return sources.size();
    }

    @Test
    void everyPageLinksHomeAndTheTipsAndCountsItsVisits() {
        for (String page : List.of("/", "/books/101", "/stats", "/nothing")) {
            var r = anonymous(page);
            assertEquals(page.equals("/") ? 4 : 2, runsOnlyItsScripts(r), page);
            assertTrue(r.body().replaceAll("<svg viewBox.*?</svg>", "").contains("<nav class=\"top\" aria-label=\"Site\"><a href=\"/stats\">Statistics</a>"
                + "<a href=\"https://bookshelf.krm-demo.org/\">Bookshelf</a></nav>"), page);
            assertTrue(r.body().contains("<p id=\"build\"><a href=\"/docs\">API</a> · <a href=\"https://github.com/krm-demo/ai-litres\""), page);
            assertTrue(r.body().contains("<p class=\"tip-line\" id=\"tip\"><a referrerpolicy=\"no-referrer-when-downgrade\""
                + " href=\"https://krm-demo.org/tips.en.html?from=books\""), page);   // the tips page leads back to this very page
            assertTrue(r.body().contains(" · <a class=\"me\" href=\"https://krm-demo.org/resume.en.html\">"), page);   // about the author, beside every tip link
            assertFalse(r.body().contains("<!--") || r.body().contains("/*S"), page);
        }
    }

    @Test
    void theCallsOfTheLambdaAreCountedApart() {
        assertTrue(anonymous("/stats").body().replaceAll("\\s*\n\\s*", "")
            .contains("Lambda calls</th><td>2</td><td>2</td><td>7</td><td>7</td>"), anonymous("/stats").body());
        assertEquals(7, json(anonymous("/api/v1/usage")).get("lambda_calls").valueStream().mapToInt(JsonNode::asInt).sum());
        calls = () -> {
            throw new IllegalStateException("AWS does not answer");
        };
        api = new LibraryApi(new Library(table.store, table.reviews, table.authors, () -> now), new OwnerKey(""), calls);
        assertEquals(200, anonymous("/stats").status());
        assertFalse(anonymous("/stats").body().contains("Lambda calls</th>"));
    }

    @Test
    void thePagesFollowTheSkinOfTheSite() {
        assertTrue(withCookie("/", "a=b; skin=pulp").body().contains("<html lang=\"en\" data-skin=\"pulp\">"));
        assertTrue(withCookie("/nothing", "skin=dark").body().contains("data-skin=\"dark\">"));
        assertTrue(withCookie("/", "skin=\"><script>").body().contains("<html lang=\"en\">"));
    }

    @Test
    void theWholeSiteSpeaksTheLanguageOfTheReader() {
        describeBooks();
        owner("PATCH", BOOKS + "/101", "{\"review_en\": \"The devil visits.\", \"my_rating\": 4, \"my_review\": \"Кот лучше всех\"}");
        // The names of the data are Russian in both languages, the texts of ours only in one.
        Map<String, List<String>> pages = Map.of(
            "/", List.of("Новое в моей библиотеке", "Newest in my library", "Найти", "Find", "недавно купленные", "newest in my library"),
            "/?q=воланд", List.of("1 книга", "1 book", "Найдено в: героях", "Found in: character", "Сбросить", "Clear"),
            "/?q=Маргорита", List.of("Вот похожие", "These are similar"),
            "/?q=абракадабра", List.of("Ничего не нашлось", "No book matches"),
            "/books/101", List.of("<th>Герои</th>", "<th>Characters</th>", "из 5, оценили 5\u00a0000 читателей litres", "of 5, from 5,000 readers on litres",
                "Мой отзыв", "My review", "электронная книга", "ebook"),
            "/stats", List.of("Чаще всего: авторы", "Top authors", "Просмотры страниц", "Page views"),
            "/docs", List.of("Этой странице нужен JavaScript", "This page needs JavaScript"),
            "/nothing", List.of("Такой страницы или книги здесь нет", "There is no such page or book here"),
            "/?sort=x", List.of("Так искать не получится: ", "This did not work"));
        pages.forEach((path, texts) -> {
            String query = path.contains("?") ? path.substring(path.indexOf('?') + 1) : null;
            Map<String, String> q = query == null ? Map.of() : Map.of(query.split("=")[0], query.split("=")[1]);
            for (int language = 0; language < 2; language++) {
                String lang = language == 0 ? "ru" : "en";
                var r = api.handle(new LibraryApi.Request("GET", path.split("\\?")[0],
                    Map.of("cookie", "lang=" + lang + "; skin=pulp", "authorization", "Bearer " + KEY), q, null));
                assertTrue(r.body().contains("<html lang=\"" + lang + "\" data-skin=\"pulp\">"), path);
                assertTrue(r.body().contains("https://krm-demo.org/tips." + lang + ".html?from=books") || path.equals("/docs"), path);
                assertTrue(r.body().contains(language == 0 ? ">Статистика</a>" : ">Statistics</a>"), path);
                assertFalse(r.body().contains("{{"), path);
                for (int i = 0; i < texts.size(); i++) {
                    assertEquals(i % 2 == language, r.body().contains(texts.get(i)), lang + " " + path + ": " + texts.get(i));
                }
                if (!path.equals("/docs")) {
                    runsOnlyItsScripts(r);
                }
            }
        });
        // Until somebody chooses, the browser does.
        assertTrue(api.handle(new LibraryApi.Request("GET", "/", Map.of("accept-language", "ru-RU,ru;q=0.9"), Map.of(), null)).body().contains("<html lang=\"ru\">"));
        assertTrue(anonymous("/").body().contains("<html lang=\"en\">"));
        // What a program gets has no language.
        assertEquals(anonymous(BOOKS).body(), withCookie(BOOKS, "lang=ru").body());
    }

    @Test
    void aBookPageShowsOneReviewInTheLanguageOfTheReader() {
        describeBooks();
        owner("PATCH", BOOKS + "/101", "{\"review_en\": \"The devil visits.\", \"my_rating\": 4}");
        String english = withCookie("/books/101", "lang=en").body();
        assertTrue(english.contains("<div lang=\"ru\" hidden=\"hidden\">") && english.contains("<div lang=\"en\">"), english);
        assertTrue(english.contains("The devil visits.") && english.contains("did not read the book through"), english);
        assertTrue(anonymous("/books/101").body().contains("<div lang=\"en\">"));
        String russian = withCookie("/books/101", "a=b; lang=ru").body();
        assertTrue(russian.contains("<div lang=\"ru\">") && russian.contains("<div lang=\"en\" hidden=\"hidden\">"), russian);
        var browser = new LibraryApi.Request("GET", "/books/101", Map.of("accept-language", "ru-RU,ru;q=0.9"), Map.of(), null);
        assertTrue(api.handle(browser).body().contains("<div lang=\"ru\">"));
        // The stars of the readers are for everyone, the owner's own ones are not.
        assertTrue(english.contains("width:96.0%") && english.contains("from 5,000 readers on litres"), english);
        assertFalse(english.contains("your own rating"));
        assertTrue(owner("GET", "/books/101", null).body().contains("width:80.0%"));
    }

    @Test
    void noPageSignsABrowserIn() {
        for (String gone : List.of("/login", "/logout", "/session")) {
            assertEquals(404, anonymous(gone).status(), gone);
            assertEquals(404, owner("GET", gone, null).status(), gone);
        }
        // The cookie of the former sign-in page opens nothing any more; the header still does.
        var old = withCookie("/", "a=b; __Host-ai-litres-key=" + KEY);
        assertEquals(200, old.status());
        assertFalse(old.body().contains("Тестова"));
        assertTrue(owner("GET", "/", null).body().contains("Тестова"));
    }

    @Test
    void oneSwitchLeavesTheBooksWithTheOwnersReviewTheLastWrittenFirst() {
        owner("PATCH", BOOKS + "/101", "{\"my_review\": \"Кот лучше всех\", \"my_rating\": 5, \"my_reviewed_at\": \"2024-06-15T09:30:00\"}");
        owner("PATCH", BOOKS + "/102", "{\"my_review\": \"Лошадь лучше\", \"my_reviewed_at\": \"2022-06-15T09:30:00\"}");
        owner("PATCH", BOOKS + "/103", "{\"my_rating\": 3}");
        assertEquals(List.of("103", "102", "101"), ids(owner("GET", BOOKS, null)));
        assertEquals(List.of("101", "102"), ids(owner("GET", BOOKS + "?my_review=true", null)));
        assertEquals(List.of("103"), ids(owner("GET", BOOKS + "?my_review=false", null)));
        assertEquals(List.of("101", "102", "103"), ids(owner("GET", BOOKS + "?sort=reviewed", null)));
        assertEquals(List.of("102", "101"), ids(owner("GET", BOOKS + "?my_review=true&sort=bought", null)));
        assertEquals(List.of("102"), ids(owner("GET", BOOKS + "?my_review=true&q=ёжик", null)));
        assertEquals(400, owner("GET", BOOKS + "?my_review=1", null).status());

        String page = owner("GET", "/?my_review=true", null).body();
        assertTrue(page.contains("name=\"my_review\" value=\"true\" checked=\"checked\"") && page.contains("<h1>My reviews: 2</h1>"), page);
        assertTrue(page.contains("2024-06-15") && !page.contains("<details class=\"more\" open"), page);
        assertTrue(owner("GET", "/?my_review=true&limit=1", null).body().contains("href=\"/?limit=1&amp;my_review=true&amp;offset=1\""));
        String all = owner("GET", "/", null).body();
        assertFalse(all.contains("checked=") || all.contains("2024-06-15"), all);

        // The switch is its own way back; with anything else there is a link to clear it all.
        assertFalse(page.contains(">Clear</a>"), page);
        assertTrue(owner("GET", "/?my_review=true&q=ёжик", null).body().contains(">Clear</a>"));

        // The review itself is in the list: open with the switch, closed without; stars alone have nothing to open.
        assertTrue(page.contains("data-reviews=\"on\"") && page.contains("<button type=\"button\" id=\"all-reviews\""), page);
        assertTrue(page.contains("<details class=\"my\" data-id=\"101\" open=\"open\">") && page.contains("<p lang=\"ru\">Кот лучше всех</p>"), page);
        assertTrue(page.contains("<span class=\"peek\" lang=\"ru\" aria-hidden=\"true\"><span>Кот лучше всех</span></span></summary>"), page);
        assertTrue(all.contains("data-reviews=\"off\"") && all.contains("<details class=\"my\" data-id=\"101\">"), all);
        assertFalse(all.contains("<button type=\"button\" id=\"all-reviews\"") || all.contains("data-id=\"103\""), all);

        // A visitor sees neither a hidden book nor that another one has stars without a review.
        owner("PATCH", BOOKS + "/103", "{\"is_public\": true}");
        assertEquals(List.of("101"), ids(anonymous(BOOKS + "?my_review=true")));
        assertEquals(List.of("103"), ids(anonymous(BOOKS + "?my_review=false")));
        assertTrue(anonymous("/?my_review=true").body().contains("<h1>My reviews: 1</h1>"));
        assertFalse(anonymous("/?my_review=true").body().contains("My rating"));
    }

    @Test
    void booksBoughtTogetherStandWithTheNewestFirst() {
        String together = "{\"title\": \"Книга\", \"authors\": [\"Автор\"], \"is_public\": true, \"purchased_at\": \"2030-01-01T10:00:00\", ";
        owner("POST", BOOKS + "/import", "[" + together + "\"litres_id\": 901, \"on_sale_at\": \"2029-01-01T00:00:00\"},"
            + together + "\"litres_id\": 902, \"on_sale_at\": \"2029-03-01T00:00:00\"},"
            + together + "\"litres_id\": 903, \"publication_date\": \"2029-02-01\"}]");
        assertEquals(List.of("902", "903", "901"), ids(anonymous(BOOKS)).subList(0, 3));
        assertEquals(List.of("902", "903", "901"), ids(anonymous(BOOKS + "?sort=bought")).subList(0, 3));
    }

    @Test
    void behindCloudFrontTheKeyComesInAnotherHeader() {
        String signature = "AWS4-HMAC-SHA256 Credential=x";
        var visitor = new HashMap<>(Map.of("authorization", signature));
        assertEquals(List.of("101"), ids(api.handle(new LibraryApi.Request("GET", BOOKS, visitor, Map.of(), null))));
        visitor.put("x-viewer-authorization", "Bearer " + KEY);
        assertEquals(3, ids(api.handle(new LibraryApi.Request("GET", BOOKS, visitor, Map.of(), null))).size());
        visitor.put("x-viewer-authorization", "Bearer wrong");
        assertEquals(401, api.handle(new LibraryApi.Request("GET", BOOKS, visitor, Map.of(), null)).status());
    }

    @Test
    void anUnknownPageAndTheCheckOfTheHealth() {
        assertEquals(404, anonymous("/nothing").status());
        assertEquals("ok", anonymous("/health").body());
    }

    // ---- caching and the Lambda event

    @Test
    void changesOfAnotherCopyAreSeenAfterTheCacheTime() {
        assertEquals(3, ids(owner("GET", BOOKS, null)).size());
        LibraryApi other = new LibraryApi(new Library(table.store, table.reviews, table.authors, () -> now),
            new OwnerKey(HexFormat.of().formatHex(OwnerKey.hash(KEY))), calls);
        assertEquals(204, other.handle(new LibraryApi.Request("DELETE", BOOKS + "/103",
            Map.of("authorization", "Bearer " + KEY), Map.of(), null)).status());
        assertEquals(3, ids(owner("GET", BOOKS, null)).size());
        now = now.plus(Library.CACHE);
        assertEquals(2, ids(owner("GET", BOOKS, null)).size());

        // A change past the service is seen too, only later.
        table.store.delete("102");
        now = now.plus(Library.CACHE);
        assertEquals(2, ids(owner("GET", BOOKS, null)).size());
        now = now.plus(Library.FULL_CACHE);
        assertEquals(1, ids(owner("GET", BOOKS, null)).size());
    }

    @Test
    void theLambdaPacksLongAnswersForThoseWhoCanUnpack() throws Exception {
        Map<String, Object> plain = new LibraryHandler().handleRequest(Map.of("rawPath", "/docs"), null);
        Map<String, Object> packed = new LibraryHandler().handleRequest(
            Map.of("rawPath", "/docs", "headers", Map.of("Accept-Encoding", "br, gzip")), null);
        assertEquals(true, packed.get("isBase64Encoded"));
        assertEquals("gzip", ((Map<?, ?>) packed.get("headers")).get("content-encoding"));
        byte[] bytes = Base64.getDecoder().decode((String) packed.get("body"));
        assertEquals(plain.get("body"), new String(new GZIPInputStream(new ByteArrayInputStream(bytes)).readAllBytes(),
            StandardCharsets.UTF_8));
        assertNull(plain.get("isBase64Encoded"));
    }

    @Test
    void lambdaEventBecomesARequest() {
        var r = LambdaHttp.request(Map.of(
            "rawPath", BOOKS, "headers", Map.of("Authorization", "Bearer x"),
            "queryStringParameters", Map.of("q", "ёж"),
            "cookies", List.of("a=1", "b=2"),
            "requestContext", Map.of("http", Map.of("method", "POST")),
            "isBase64Encoded", true,
            "body", Base64.getEncoder().encodeToString("{\"title\":\"Ёж\"}".getBytes(StandardCharsets.UTF_8))));
        assertEquals("POST", r.method());
        assertEquals("Bearer x", r.headers().get("authorization"));
        assertEquals("a=1; b=2", r.headers().get("cookie"));
        assertEquals("ёж", r.query().get("q"));
        assertEquals("{\"title\":\"Ёж\"}", r.body());
        assertNull(LambdaHttp.request(Map.of()).body());
    }
}
