package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.krmdemo.litres.LibraryApi.Request;
import org.krmdemo.litres.LibraryApi.Response;

import com.sun.net.httpserver.HttpServer;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** The closed shelf from the HTTP request down to DynamoDB Local, with a pretended Google. All people and files are invented. */
class ShelfSiteTest {

    static final String SITE = "https://shelf.example.com";
    static final String HEADING = "Secret heading";
    static final String OWNER = "owner@example.com";
    /** Too long for a real address there: Gmail allows 30 letters. */
    static final String READER = "The.Invented.Reader.Of.This.Closed.Shelf@gmail.com";
    static final String CONFIG = """
        {"heading": "Secret heading", "people": [
          {"email": "owner@example.com", "role": "owner"},
          {"email": "theinventedreaderofthisclosedshelf@gmail.com", "role": "reader"}]}""";
    static final String NOBODY = "{\"heading\": \"Secret heading\", \"people\": []}";
    static final String COMPUTER = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15";
    static final String PHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    static final ShelfSecrets SECRETS = ShelfSecrets.of("{\"web\": {\"client_id\": \"client-1\", \"client_secret\": \"s3cret\"}}",
        "0123456789abcdef0123456789abcdef");

    LocalTable table;
    HttpServer google;
    /** The claims in the next token of Google, and what it was asked. */
    Map<String, Object> claims = new HashMap<>();
    List<String> asked = new ArrayList<>();
    Instant now = Instant.parse("2026-12-27T12:00:00Z");
    String config = CONFIG;
    ShelfSite site;

    @BeforeEach
    void setUp() throws Exception {
        table = new LocalTable();
        book("101", "Мастер и Маргарита", true, Map.of("gist", "Одна строка", "review_ru", "Дьявол приезжает в Москву",
            "sent", List.of(Map.of("to", "somebody", "date", "2020-01-05"), Map.of("to", "somebody", "date", "2021-02-03", "by", "email"))));
        book("102", "Ёжик <b>в тумане</b>", true, Map.of("gist", "Ёжик идёт в гости", "cover",
            Map.of("path", "/pictures/covers/102/0123456789ab", "widths", List.of(160, 320), "width", 640, "height", 900)));
        book("103", "Тайная книга", false, Map.of());
        book("104", "Книга без файла", true, Map.of());
        file("a1", "101", "2019-01-01T00:00:00Z", "Old_Master.mobi");
        file("a2", "101", "2020-01-01T00:00:00Z", "Bulgakov_Master.mobi.prc");
        file("b1", "102", "2024-05-05T00:00:00Z", "Ёжик в тумане.prc");
        file("c1", "103", "2025-05-05T00:00:00Z", "Hidden.prc");
        file("d1", null, "2018-05-05T00:00:00Z", "Unknown.prc");

        google = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        google.createContext("/token", x -> {
            asked.add(URLDecoder.decode(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8));
            byte[] body = claims.isEmpty() ? "{\"error\": \"invalid_grant\"}".getBytes(StandardCharsets.UTF_8)
                : LibraryApi.JSON.writeValueAsBytes(Map.of("id_token", "e30."
                    + Base64.getUrlEncoder().withoutPadding().encodeToString(LibraryApi.JSON.writeValueAsBytes(claims)) + ".sig"));
            x.sendResponseHeaders(claims.isEmpty() ? 400 : 200, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        google.start();
        site = new ShelfSite(new Shelf(table.store, table.shelf, () -> now), () -> ShelfConfig.parse(config), () -> SECRETS,
            new GoogleSignIn(URI.create("http://127.0.0.1:" + google.getAddress().getPort() + "/token"), SITE + "/callback", () -> now),
            f -> "https://bucket.example.com/" + f.s3Key() + "#" + f.name(), SITE, () -> now);
    }

    @AfterEach
    void tearDown() {
        google.stop(0);
        table.close();
    }

    void book(String id, String title, boolean isPublic, Map<String, Object> more) {
        Map<String, Object> book = new HashMap<>(more);
        book.putAll(Map.of("id", id, "title", title, "authors", List.of("Автор " + id), "is_public", isPublic));
        table.store.merge(book);
    }

    void file(String sha256, String bookId, String date, String name) {
        Map<String, AttributeValue> item = new HashMap<>(Map.of("sha256", AttributeValue.fromS(sha256),
            "title", AttributeValue.fromS("Title " + sha256), "authors", AttributeValue.fromL(List.of()),
            "fileDate", AttributeValue.fromS(date), "s3Key", AttributeValue.fromS("books/" + sha256 + ".mobi"),
            "fileNames", AttributeValue.fromL(List.of(AttributeValue.fromS(name)))));
        if (bookId != null) {
            item.put("litresId", AttributeValue.fromS(bookId));
        }
        table.db.putItem(p -> p.tableName("files").item(item));
    }

    // ---- requests

    Response call(String method, String path, String browser, String cookie, Map<String, String> more) {
        Map<String, String> headers = new HashMap<>(more);
        headers.put("user-agent", browser);
        headers.put("x-viewer-ip", "203.0.113.7");
        if (cookie != null) {
            headers.put("cookie", cookie);
        }
        return site.handle(new Request(method, path, headers, Map.of(), null));
    }

    Response get(String path, String email) {
        return call("GET", path, COMPUTER, session(email), Map.of());
    }

    String session(String email) {
        return pair(ShelfSession.signIn(new ShelfSession.Account(email, "id-of-" + email), SECRETS.cookieKey(), now));
    }

    /** The history of all books: each download as its book and its time. */
    List<String> downloads() {
        return table.shelf.downloads().stream().map(d -> d.get("bookId") + " " + d.get("downloadedAt")).sorted().toList();
    }

    static String pair(String setCookie) {
        return setCookie.split(";")[0];
    }

    /** Goes through the whole sign-in with these claims in the token. */
    Response signIn(Map<String, Object> changed) {
        Response login = call("GET", "/login", COMPUTER, null, Map.of());
        assertEquals(302, login.status());
        Matcher state = Pattern.compile("[?&]state=([0-9a-f]{64})(&|$)").matcher(login.headers().get("location"));
        assertTrue(state.find());
        claims = new HashMap<>(Map.of("iss", "https://accounts.google.com", "aud", "client-1", "nonce", state.group(1),
            "exp", now.getEpochSecond() + 3600, "sub", "1234567890", "email", READER, "email_verified", true));
        claims.putAll(changed);
        return site.handle(new Request("GET", "/callback", Map.of("cookie", pair(login.headers().get("set-cookie"))),
            Map.of("code", "4/abc", "state", state.group(1)), null));
    }

    /** The ids of the books from the top of the page to its end. */
    static List<String> order(String page) {
        return Pattern.compile("<li id=\"b-([0-9]+)\"").matcher(page).results().map(m -> m.group(1)).toList();
    }

    static void noBooks(Response r) {
        for (String secret : List.of("Мастер", "тумане", "Тайная", HEADING, OWNER)) {
            assertFalse(r.body().contains(secret), secret);
        }
        assertFalse(r.headers().getOrDefault("location", "").contains("bucket"));
    }

    // ---- who may come in

    @Test
    void aStrangerSeesOnlyTheSignInPageAtEveryAddress() {
        for (String path : List.of("/", "/download/101", "/download/file/d1", "/history/101", "/books/101", "/robots.txt", "/icon.svg")) {
            Response r = call("GET", path, COMPUTER, null, Map.of());
            assertEquals(401, r.status(), path);
            assertTrue(r.body().contains("Войти через Google"), path);
            assertEquals("noindex, nofollow", r.headers().get("x-robots-tag"));
            noBooks(r);
        }
        assertEquals(401, call("POST", "/reset/101", COMPUTER, null, Map.of("origin", SITE)).status());
        assertTrue(table.shelf.downloads().isEmpty());
    }

    @Test
    void googleSignInLetsInThoseOnTheList() {
        Response in = signIn(Map.of());
        assertEquals(302, in.status(), in.body());
        assertEquals("/", in.headers().get("location"));
        String cookie = in.headers().get("set-cookie");
        assertTrue(cookie.startsWith("__Host-shelf-session=") && cookie.endsWith("; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=7776000"), cookie);
        Response page = call("GET", "/", COMPUTER, pair(cookie), Map.of());
        assertEquals(200, page.status());
        assertTrue(page.body().contains(HEADING));
        call("GET", "/download/101", COMPUTER, pair(cookie), Map.of());
        assertEquals("1234567890", table.shelf.downloads("101").getFirst().get("googleId"));
        assertTrue(asked.getFirst().contains("code=4/abc") && asked.getFirst().contains("client_secret=s3cret")
            && asked.getFirst().contains("redirect_uri=" + SITE + "/callback"), asked.getFirst());
    }

    @Test
    void theSignInAsksGoogleOnlyForTheAddress() {
        String google = call("GET", "/login", COMPUTER, null, Map.of()).headers().get("location");
        assertTrue(google.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"), google);
        assertTrue(google.contains("&scope=openid+email&"), google);
        assertFalse(google.contains("s3cret"));
    }

    @Test
    void othersAreRefusedWithoutASession() {
        Response stranger = signIn(Map.of("email", "stranger@example.com"));
        assertEquals(403, stranger.status());
        assertTrue(stranger.body().contains("stranger@example.com"));
        assertNull(stranger.headers().get("set-cookie"));
        noBooks(stranger);
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("email_verified", false), Map.of("aud", "client-2"),
            Map.of("nonce", "another"), Map.of("iss", "https://example.com"), Map.of("exp", 1), Map.of("sub", ""))) {
            Response r = signIn(wrong);
            assertTrue(r.status() >= 400, wrong.toString());
            assertNull(r.headers().get("set-cookie"), wrong.toString());
            noBooks(r);
        }
    }

    @Test
    void anAnswerOfGoogleCountsOnlyInTheBrowserThatAsked() {
        claims.put("email", READER);
        for (String cookie : List.of("", "__Host-shelf-sign-in=other")) {
            Response r = site.handle(new Request("GET", "/callback", Map.of("cookie", cookie), Map.of("code", "x", "state", "s"), null));
            assertEquals(400, r.status());
        }
        assertTrue(asked.isEmpty());
        // A used code: Google answers 400.
        claims.clear();
        Response again = site.handle(new Request("GET", "/callback", Map.of("cookie", "__Host-shelf-sign-in=s"),
            Map.of("code", "x", "state", "s"), null));
        assertEquals(400, again.status());
        assertTrue(again.body().contains("Попробуйте ещё раз"));
    }

    @Test
    void aRemovedAddressAndAnOldOrForgedCookieLoseAccessAtOnce() {
        String cookie = session(READER);
        assertEquals(200, call("GET", "/", COMPUTER, cookie, Map.of()).status());
        config = NOBODY;
        assertEquals(401, call("GET", "/", COMPUTER, cookie, Map.of()).status());
        assertEquals(401, call("GET", "/download/101", COMPUTER, cookie, Map.of()).status());
        config = CONFIG;
        String forged = pair(ShelfSession.signIn(new ShelfSession.Account(OWNER, "1"), "another key", now));
        assertEquals(401, call("GET", "/", COMPUTER, forged, Map.of()).status());
        now = now.plus(Duration.ofDays(90));
        assertEquals(401, call("GET", "/", COMPUTER, cookie, Map.of()).status());
        assertTrue(ShelfSession.signOut().endsWith("Max-Age=0"));
    }

    @Test
    void anAddressOutsideTheListGetsNothingEvenWithAGoodCookie() {
        get("/download/101", READER);
        String cookie = session("stranger@example.com");
        for (String path : List.of("/", "/download/101", "/download/103", "/download/file/d1", "/history/101", "/anything")) {
            Response r = call("GET", path, COMPUTER, cookie, Map.of());
            assertEquals(401, r.status(), path);
            noBooks(r);
        }
        assertEquals(401, call("POST", "/reset/101", COMPUTER, cookie, Map.of("origin", SITE)).status());
        assertEquals(1, table.shelf.downloads().size());
    }

    @Test
    void aBrokenConfigurationLetsNobodyInAndTellsNothing() {
        config = "{\"heading\": \"Secret heading\", \"people\": [{\"email\": \"owner@example.com\"}]}";
        Response r = get("/", OWNER);
        assertEquals(500, r.status());
        noBooks(r);
        String message = assertThrows(IllegalStateException.class, () -> ShelfConfig.parse("[owner@example.com")).getMessage();
        assertFalse(message.contains("owner"));
        assertThrows(IllegalStateException.class, () -> ShelfSecrets.of("{}", SECRETS.cookieKey()));
        assertFalse(SECRETS.toString().contains("s3cret"));
    }

    // ---- the page

    @Test
    void theNewestFileComesFirstAndEveryBookOnce() throws Exception {
        String page = get("/", READER).body();
        assertTrue(page.indexOf("в тумане") < page.indexOf("Мастер и Маргарита"));
        assertEquals(2, page.split("<li ", -1).length - 1);
        assertTrue(page.contains("Новых: 1 · Уже скачаны или отправлены: 1"));
        assertTrue(page.contains("Дьявол приезжает в Москву") && page.contains("Ёжик идёт в гости") && !page.contains("Одна строка"));
        assertTrue(page.contains("Отправлена по почте 03.02.2021"));
        assertFalse(page.contains("somebody"));
        assertTrue(page.contains("Ёжик &lt;b&gt;в тумане&lt;/b&gt;"));
        assertTrue(page.contains("src=\"https://books.krm-demo.org/pictures/covers/102/0123456789ab-160.webp\""));
        assertFalse(page.contains("Книга без файла"));
        assertFalse(page.contains("Сбросить отметку:"));
        for (String owners : List.of("Тайная", "Title d1", "Файлы без книги")) {
            assertFalse(page.contains(owners), owners);
            assertTrue(get("/", OWNER).body().contains(owners), owners);
        }
        for (String left : List.of("/*STYLE*/", "/*ICON*/", "/*SCRIPT*/", "<!--", " th:")) {
            assertFalse(page.contains(left), left);
        }
    }

    @Test
    void aChangeOfABookReachesThePage() {
        assertFalse(get("/", READER).body().contains("Новое название"));
        table.store.update("101", Map.of("title", "Новое название"), Set.of());
        table.store.changed();
        assertTrue(get("/", READER).body().contains("Новое название"));
    }

    @Test
    void thePageRunsItsOwnScriptAndFollowsTheSkin() {
        Response page = call("GET", "/", COMPUTER, session(READER) + "; skin=pulp", Map.of());
        assertTrue(page.body().contains("<html lang=\"ru\" data-skin=\"pulp\">"));
        String script = page.body().substring(page.body().lastIndexOf("<script>") + 8, page.body().lastIndexOf("</script>"));
        assertTrue(page.headers().get("content-security-policy").contains(Pages.source(script)));
        assertTrue(call("GET", "/", COMPUTER, "skin=<x>", Map.of()).body().contains("<html lang=\"ru\">"));
    }

    // ---- the downloads

    @Test
    void aDownloadFromAComputerIsMarkedAndTheLastOneCounts() {
        String version = table.store.version();
        Response r = get("/download/101", READER);
        assertEquals(302, r.status());
        assertEquals("https://bucket.example.com/books/a2.mobi#Bulgakov_Master.mobi.prc", r.headers().get("location"));
        assertEquals(List.of("101 2026-12-27T12:00:00.000Z"), downloads());
        now = now.plusSeconds(3600);
        get("/download/101", OWNER);
        assertEquals(List.of("101 2026-12-27T12:00:00.000Z", "101 2026-12-27T13:00:00.000Z"), downloads());
        String page = get("/", READER).body();
        assertTrue(page.contains("<time datetime=\"2026-12-27T13:00:00.000Z\">27.12.2026, 08:00</time>"), page);
        assertEquals(1, page.split("✓ Скачана", -1).length - 1);
        // The table of the books, with the marks of sent ones, stays as it was.
        assertEquals(version, table.store.version());
        assertEquals(2, ((List<?>) table.store.get("101").orElseThrow().get("sent")).size());
    }

    @Test
    void downloadedBooksGoDownAndTheirButtonIsQuiet() {
        // The newest file of all is that of 105, then 102. The book 101 was sent by email, which counts as downloaded.
        book("105", "Самая новая", true, Map.of());
        table.store.changed();
        file("e1", "105", "2026-05-05T00:00:00Z", "New.prc");
        String heading = "Уже скачаны или отправлены по почте</h2>";
        String page = get("/", READER).body();
        assertTrue(page.contains("Новых: 2 · Уже скачаны или отправлены: 1"));
        assertEquals(List.of("105", "102", "101"), order(page));
        assertTrue(page.indexOf("id=\"b-102\"") < page.indexOf(heading) && page.indexOf(heading) < page.indexOf("id=\"b-101\""));
        assertTrue(page.contains("<a class=\"open\" href=\"/download/105\"") && page.contains("<a class=\"again\" href=\"/download/101\""));
        assertFalse(page.contains("<a class=\"open\" href=\"/download/101\"") || page.contains("<a class=\"again\" href=\"/download/105\""));
        // The last one taken comes first in its part, and a reset brings a book back to the top.
        get("/download/105", READER);
        assertEquals(List.of("102", "105", "101"), order(get("/", READER).body()));
        now = now.plusSeconds(60);
        get("/download/101", READER);
        assertEquals(List.of("102", "101", "105"), order(get("/", READER).body()));
        call("POST", "/reset/105", COMPUTER, session(OWNER), Map.of("origin", SITE));
        assertEquals(List.of("105", "102", "101"), order(get("/", READER).body()));
    }

    @Test
    void theHistoryOfABookKeepsEveryDownloadForTheOwner() {
        get("/download/102", READER);
        now = now.plusMillis(1);
        call("GET", "/download/102", PHONE, session(OWNER), Map.of());
        now = now.plusSeconds(60);
        call("GET", "/download/102", "Mozilla/5.0 (Windows NT 10.0) <b>" + "x".repeat(600), session(READER), Map.of());
        get("/download/101", READER);
        assertEquals(Map.of("bookId", "102", "downloadedAt", "2026-12-27T12:00:00.000Z", "computer", true, "email", READER,
            "googleId", "id-of-" + READER, "ip", "203.0.113.7", "userAgent", COMPUTER), table.shelf.downloads("102").getLast());
        assertEquals(500, table.shelf.downloads("102").getFirst().get("userAgent").toString().length());
        assertEquals(List.of("2026-12-27T12:01:00.001Z", "2026-12-27T12:00:00.001Z", "2026-12-27T12:00:00.000Z"),
            table.shelf.downloads("102").stream().map(d -> d.get("downloadedAt")).toList());

        assertEquals(204, call("POST", "/reset/102", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertEquals(3, table.shelf.downloads("102").size());
        now = now.plusSeconds(60);
        get("/download/102", READER);
        String page = get("/history/102", OWNER).body();
        assertEquals(4, page.split("203\\.0\\.113\\.7", -1).length - 1, page);
        assertEquals(2, page.split("отметка сброшена 27.12.2026, 07:01", -1).length - 1, page);
        assertEquals(1, page.split(">с компьютера<", -1).length - 1);
        assertEquals(1, page.split(">с телефона или планшета, без отметки<", -1).length - 1);
        assertTrue(page.indexOf("27.12.2026, 07:02") < page.indexOf("27.12.2026, 07:00"));
        assertTrue(page.contains("Ёжик &lt;b&gt;в тумане&lt;/b&gt;") && page.contains("&lt;b&gt;xxx") && page.contains(READER));
        assertFalse(page.contains("Мастер") || page.contains(" th:") || page.contains("<!--"));

        assertTrue(get("/history/103", OWNER).body().contains("Эту книгу ещё не скачивали"));
        assertEquals(404, get("/history/999", OWNER).status());
        assertEquals(404, get("/history/", OWNER).status());
        for (String path : List.of("/history/102", "/history/103", "/history/999")) {
            Response r = get(path, READER);
            assertEquals(404, r.status(), path);
            assertFalse(r.body().contains("203.0.113.7"));
        }
        assertTrue(get("/", OWNER).body().contains("href=\"/history/102\""));
        assertFalse(get("/", OWNER).body().contains("href=\"/history/103\""));
        assertFalse(get("/", READER).body().contains("/history/"));
    }

    @Test
    void aPhoneGetsTheFileButLeavesNoMark() {
        Response r = call("GET", "/download/102", PHONE, session(READER), Map.of());
        assertEquals("https://bucket.example.com/books/b1.mobi#Ёжик в тумане.prc", r.headers().get("location"));
        assertEquals(false, table.shelf.downloads("102").getFirst().get("computer"));
        assertFalse(get("/", OWNER).body().contains("✓ Скачана"));
        assertTrue(call("GET", "/", PHONE, session(READER), Map.of()).body().contains("отметка о скачивании не появится"));
        assertFalse(get("/", READER).body().contains("отметка о скачивании не появится"));
    }

    @Test
    void onlyThePressedButtonOfThePageCounts() {
        for (var headers : List.of(Map.of("sec-fetch-site", "cross-site"), Map.of("sec-purpose", "prefetch"))) {
            assertEquals("/", call("GET", "/download/101", COMPUTER, session(READER), headers).headers().get("location"));
        }
        assertEquals("/", call("HEAD", "/download/101", COMPUTER, session(READER), Map.of()).headers().get("location"));
        assertTrue(table.shelf.downloads().isEmpty());
    }

    @Test
    void hiddenBooksAndLostFilesAreForTheOwnerOnly() {
        assertEquals(302, get("/download/103", OWNER).status());
        assertEquals("https://bucket.example.com/books/d1.mobi#Unknown.prc", get("/download/file/d1", OWNER).headers().get("location"));
        assertEquals(List.of("103 2026-12-27T12:00:00.000Z"), downloads());
        for (String path : List.of("/download/103", "/download/file/d1", "/download/file/a1", "/download/104", "/download/999", "/download/")) {
            Response r = get(path, READER);
            assertEquals(404, r.status(), path);
            noBooks(r);
        }
    }

    @Test
    void onlyTheOwnerResetsAMarkAndOnlyOnTheShelf() {
        get("/download/101", READER);
        assertTrue(get("/", OWNER).body().contains("data-id=\"101\""));
        assertEquals(403, call("POST", "/reset/101", COMPUTER, session(READER), Map.of("origin", SITE)).status());
        assertEquals(403, call("POST", "/reset/101", COMPUTER, session(OWNER), Map.of("origin", "https://example.com")).status());
        assertEquals(403, call("POST", "/reset/101", COMPUTER, session(OWNER), Map.of()).status());
        assertEquals(405, get("/reset/101", OWNER).status());
        assertNull(table.shelf.downloads("101").getFirst().get("resetAt"));
        assertEquals(204, call("POST", "/reset/101", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertEquals("2026-12-27T12:00:00.000Z", table.shelf.downloads("101").getFirst().get("resetAt"));
        assertFalse(get("/", OWNER).body().contains("✓ Скачана"));
    }

    @Test
    void whatCallsItselfAComputer() {
        String windows = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36";
        String tablet = "Mozilla/5.0 (Linux; Android 15; SM-X710) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36";
        assertTrue(ShelfSite.computer(Map.of("user-agent", COMPUTER)));
        assertTrue(ShelfSite.computer(Map.of("user-agent", windows, "sec-ch-ua-mobile", "?0", "sec-ch-ua-platform", "\"Windows\"")));
        assertFalse(ShelfSite.computer(Map.of("user-agent", PHONE)));
        assertFalse(ShelfSite.computer(Map.of("user-agent", tablet)));
        assertFalse(ShelfSite.computer(Map.of("user-agent", windows, "sec-ch-ua-mobile", "?1")));
        assertFalse(ShelfSite.computer(Map.of("user-agent", "Mozilla/5.0 (X11; Linux x86_64) Chrome/143.0.0.0", "sec-ch-ua-platform", "\"Android\"")));
        assertFalse(ShelfSite.computer(Map.of()));
    }

    // ---- the parts for AWS

    @Test
    void aLinkWorksForOneMinuteAndNamesTheFile() {
        try (S3Presigner presigner = S3Presigner.builder().region(Region.US_EAST_1)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIDEXAMPLE", "secret"))).build()) {
            String link = URLDecoder.decode(new ShelfLinks(presigner, "files").apply(new Shelf.BookFile("books/b1.mobi", "Ёж 1.prc")),
                StandardCharsets.UTF_8);
            assertTrue(link.contains("files") && link.contains("/books/b1.mobi?") && link.contains("X-Amz-Expires=60")
                && link.contains("X-Amz-SignedHeaders=host&"), link);
            assertTrue(link.contains("attachment; filename=\"__ 1.prc\"; filename*=UTF-8''%D0%81%D0%B6%201.prc"), link);
        }
    }

    @Test
    void theExampleOfTheConfigurationIsValid() throws Exception {
        ShelfConfig example = ShelfConfig.parse(Files.readString(Path.of("infra/bookshelf.example.json")));
        assertTrue(example.people().containsValue(ShelfConfig.Role.OWNER) && example.people().containsValue(ShelfConfig.Role.READER));
        assertTrue(example.people().keySet().stream().allMatch(e -> e.endsWith("@example.com")));
        assertTrue(ShelfConfig.parse(CONFIG).role(READER.replace("@gmail", "+kindle@googlemail")).isPresent());
        assertTrue(ShelfConfig.parse(CONFIG).role("owner+x@example.com").isEmpty());
    }
}
