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
import java.util.stream.Collectors;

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
          {"email": "theinventedreaderofthisclosedshelf@gmail.com", "role": "reader", "name": "Читатель"}]}""";
    static final String NOBODY = "{\"heading\": \"Secret heading\", \"people\": []}";
    static final String COMPUTER = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15";
    static final String PHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    static final String TABLET = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36";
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

    /** The ids of the books that the page shows before anybody touches its two switches. */
    static List<String> shown(String page) {
        return Pattern.compile("<li id=\"b-([0-9]+)\"[^>]*>").matcher(page).results().filter(m -> !m.group().contains(" hidden"))
            .map(m -> m.group(1)).toList();
    }

    /** What the page has between this book and the next one. */
    static String line(String page, String id) {
        return page.substring(page.indexOf("<li id=\"b-" + id + "\"")).split("</li>")[0];
    }

    /** What stands at the top: the number, its words and the last download. */
    static String state(String page) {
        return Pattern.compile("<section id=\"state\".*?</section>", Pattern.DOTALL).matcher(page).results().findFirst().orElseThrow()
            .group().replaceAll("<[^>]*>", "").replaceAll("(\\s|&#160;)+", " ").strip();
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
        for (String path : List.of("/", "/download/101", "/download/file/d1", "/history", "/history/101", "/visits", "/books/101", "/robots.txt", "/icon.svg")) {
            Response r = call("GET", path, COMPUTER, null, Map.of());
            assertEquals(401, r.status(), path);
            assertTrue(r.body().contains("Войти через Google"), path);
            assertEquals("noindex, nofollow", r.headers().get("x-robots-tag"));
            noBooks(r);
        }
        assertEquals(401, call("POST", "/clear/101", COMPUTER, null, Map.of("origin", SITE)).status());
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
        for (String path : List.of("/", "/download/101", "/download/103", "/download/file/d1", "/history", "/history/101", "/visits", "/clear/101", "/recommend/101", "/anything")) {
            Response r = call("GET", path, COMPUTER, cookie, Map.of());
            assertEquals(401, r.status(), path);
            noBooks(r);
        }
        assertEquals(401, call("POST", "/clear/101", COMPUTER, cookie, Map.of("origin", SITE)).status());
        assertEquals(1, table.shelf.downloads().size());
    }

    @Test
    void theHeadingSpeaksTheLanguageOfThePage() {
        // Without an English heading the page has the only one there is.
        assertEquals(List.of(HEADING, HEADING), headings("; lang=en"));
        for (String blank : List.of("\"  \"", "null", "7")) {
            config = CONFIG.replace("\"people\"", "\"heading_en\": " + blank + ", \"people\"");
            assertEquals(List.of(HEADING, HEADING), headings("; lang=en"));
        }
        config = CONFIG.replace("\"people\"", "\"heading_en\": \"Hidden words\", \"people\"");
        assertEquals(List.of("Hidden words", "Hidden words"), headings("; lang=en"));
        assertEquals(List.of(HEADING, HEADING), headings("; lang=ru"));
        assertEquals(List.of(HEADING, HEADING), headings(""));
        for (String language : List.of("lang=en", "lang=ru")) {
            String signIn = call("GET", "/", COMPUTER, language, Map.of()).body();
            assertFalse(signIn.contains("Hidden words") || signIn.contains(HEADING));
        }
    }

    /** The name of the tab and the heading of the list. */
    private List<String> headings(String language) {
        String page = call("GET", "/", COMPUTER, session(READER) + language, Map.of()).body();
        return Pattern.compile("<(title|h1)>(.*?)</\\1>").matcher(page).results().map(m -> m.group(2)).toList();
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

    // ---- the owner on behalf of a reader

    /** The owner has chosen this reader on the page: the new cookie. */
    private String onBehalf(String cookie, String mailbox) {
        Matcher link = Pattern.compile("href=\"/as/([0-9a-f]{16})\\?to=/\">[^<]*(?:<small class=\"soft\">" + Pattern.quote(mailbox) + "<|</a>)")
            .matcher(call("GET", "/", COMPUTER, cookie, Map.of("sec-fetch-dest", "empty")).body());
        assertTrue(link.find());
        Response r = lookAs(link.group(1), cookie, "/", Map.of());
        assertEquals(302, r.status());
        return pair(r.headers().get("set-cookie"));
    }

    private Response lookAs(String who, String cookie, String to, Map<String, String> more) {
        Map<String, String> headers = new HashMap<>(more);
        headers.put("cookie", cookie);
        return site.handle(new Request("GET", "/as/" + who, headers, Map.of("to", to), null));
    }

    /** An address at the top of a page: it may break before its @. */
    private static String name(String email) {
        return "<span>" + email.replace("@", "</span><wbr><span>@") + "</span>";
    }

    private static final String READERS_MAILBOX = ShelfConfig.mailbox(READER);

    @Test
    void onBehalfOfAReaderEveryPageIsThatOfTheReader() {
        get("/download/101", READER);
        now = now.plusSeconds(1);
        get("/download/102", OWNER);
        String as = onBehalf(session(OWNER), READERS_MAILBOX);
        // The reader who signed in with the plain spelling of the address.
        String reader = session(READERS_MAILBOX);
        String bar = "<div class=\"behalf\" role=\"note\"><div><b>" + OWNER + " (я от имени: Читатель)</b>";
        for (String path : List.of("/", "/history", "/history/101", "/history/103", "/visits", "/download/103", "/download/file/d1", "/nothing")) {
            Map<String, String> script = Map.of("sec-fetch-dest", "empty");
            Response real = call("GET", path, COMPUTER, reader, script);
            Response seen = call("GET", path, COMPUTER, as, script);
            assertTrue(seen.body().contains(bar) && seen.body().contains(">Вернуться к себе</a>"), path);
            String shown = real.body().replaceAll("(?s)<script>.*?</script>", "");
            assertFalse(shown.contains("class=\"behalf\"") || shown.contains("/as/") || shown.contains("(я от"), path);
            assertEquals(real.status(), seen.status(), path);
            // The counter gets the visits of the readers, and this is none.
            String expected = real.body().replace("<script src=\"https://visits.krm-demo.org/visits.js\" defer></script>", "");
            assertEquals(expected.replaceAll("\\s+", " "),
                seen.body().replaceFirst("(?s)<div class=\"behalf\".*?</div></div>", "").replace("Читатель (я от имени)", "Читатель (я)").replaceAll("\\s+", " "), path);
        }
        assertTrue(get("/", OWNER).body().contains(name(OWNER) + " (я)</span><span class=\"ways\"><details class=\"eyes\">"));
        assertTrue(call("GET", "/visits", COMPUTER, as + "; lang=en", Map.of()).body().contains(OWNER + " (me on behalf of Читатель)</b>"));
    }

    @Test
    void theListsSayWhoLooks() throws Exception {
        get("/download/101", READER);
        now = now.plusSeconds(1);
        get("/download/102", OWNER);
        String as = onBehalf(session(OWNER), READERS_MAILBOX);
        for (var look : Map.of(session(OWNER), OWNER + " (я)", session(READER), "Читатель (я)", as, "Читатель (я от имени)").entrySet()) {
            for (String path : List.of("/visits", "/history", "/")) {
                String page = call("GET", path, COMPUTER, look.getKey(), Map.of("sec-fetch-dest", "empty")).body()
                    .replaceAll("(?s)<script>.*?</script>|<div class=\"behalf\".*?</div></div>|<div class=\"soft who\">.*?</div>", "");
                assertTrue(page.contains(look.getValue()), path + look.getValue());
                // Nobody else has a mark.
                assertFalse(page.replace(look.getValue(), "").contains("(я"), path + look.getValue());
            }
        }
        assertTrue(call("GET", "/visits", COMPUTER, as + "; lang=en", Map.of()).body().contains("Читатель (me on behalf of)&quot;"));
    }

    @Test
    void nobodyButTheOwnerSeesNumbersWithVisitsOfTheOwner() throws Exception {
        get("/", OWNER);
        now = now.plusSeconds(1);
        get("/", OWNER);
        now = now.plusSeconds(1);
        String own = "<p class=\"visits\" id=\"visits\" data-counted=\"{";
        String none = "&quot;rows&quot;:[]";
        String as = onBehalf(session(OWNER), READERS_MAILBOX);
        String line = call("GET", "/", COMPUTER, as, Map.of()).body();
        assertTrue(line.contains(own) && line.contains(none), line);
        // This opening of the reader is there already. The line of the owner comes from the shared counter, with everything in it.
        line = get("/", READER).body();
        assertTrue(line.contains(own) && !line.contains(none), line);
        assertTrue(line.contains("&quot;n&quot;:1") && line.contains("&quot;day&quot;:&quot;2026-12-27&quot;"), line);
        assertTrue(get("/", OWNER).body().contains("<p class=\"visits\" id=\"visits\"><a"));

        // The script leaves out what the shared counter saw before the names.
        assertEquals(true, visits(OWNER).get("before"));
        assertEquals(false, visits(READER).get("before"));
        for (String cookie : List.of(session(READER), as)) {
            String page = call("GET", "/visits", COMPUTER, cookie, Map.of()).body();
            assertTrue(page.contains("Счёт идёт с 27.12.2026."), page);
            assertFalse(page.contains("Имена записываются") || page.contains("есть и посещения владельца"), page);
        }
        assertTrue(get("/visits", OWNER).body().contains("До 27.12.2026 в этих числах есть и посещения владельца."));
    }

    @Test
    void lookingOnBehalfOfAReaderLeavesNoTraceAndChangesNothing() throws Exception {
        String as = onBehalf(session(OWNER), READERS_MAILBOX);
        String version = table.store.version();
        call("GET", "/", COMPUTER, as, Map.of("sec-fetch-dest", "document"));
        assertNull(visits(OWNER).get("since"));

        for (String browser : List.of(COMPUTER, PHONE)) {
            Response r = call("GET", "/download/101", browser, as, Map.of());
            assertEquals(409, r.status());
            assertTrue(r.body().contains("книга не скачана и ничего не записано") && r.body().contains("class=\"behalf\""));
            noFile(r);
        }
        Response r = call("GET", "/download/101", COMPUTER, as + "; lang=en", Map.of("accept", "application/json"));
        assertEquals(409, r.status());
        assertEquals("You are looking on behalf of a reader, so the book is not downloaded and nothing is recorded. The reader would get it.", r.body());
        for (String path : List.of("/clear/101", "/unrecommend/101", "/recommend/103")) {
            assertEquals(403, call("POST", path, COMPUTER, as, Map.of("origin", SITE)).status());
        }
        assertTrue(downloads().isEmpty());
        assertEquals(version, table.store.version());

        String me = pair(lookAs("me", as, "/", Map.of()).headers().get("set-cookie"));
        assertEquals(session(OWNER), me);
        assertEquals(302, call("GET", "/download/103", COMPUTER, me, Map.of()).status());
        assertEquals(OWNER, table.shelf.downloads("103").getFirst().get("email"));
    }

    private static void noFile(Response r) {
        assertFalse(r.headers().containsKey("location") || r.body().contains("bucket.example.com"));
    }

    @Test
    void onlyTheOwnerLooksOnBehalfOfSomebody() {
        config = CONFIG.replace("]}", ", {\"email\": \"second@example.com\", \"role\": \"reader\", \"name\": \"Второй\"}]}");
        String second = ShelfSession.id("second@example.com", SECRETS.cookieKey());
        // An address does nothing for a reader, and nothing at all for a stranger.
        for (String who : List.of(second, "me", ShelfSession.id(OWNER, SECRETS.cookieKey()))) {
            Response r = lookAs(who, session(READER), "/", Map.of());
            assertEquals(404, r.status());
            assertNull(r.headers().get("set-cookie"));
            assertEquals(401, lookAs(who, "a=b", "/", Map.of()).status());
        }
        // Even a cookie with a good signature does nothing for a reader.
        String forged = pair(ShelfSession.as(new ShelfSession.Session(new ShelfSession.Account(READER, "1"), "second@example.com",
            now.plusSeconds(60)), OWNER, SECRETS.cookieKey(), now));
        for (String path : List.of("/", "/history", "/visits")) {
            Map<String, String> script = Map.of("sec-fetch-dest", "empty");
            assertEquals(call("GET", path, COMPUTER, session(READER), script).body(), call("GET", path, COMPUTER, forged, script).body());
        }
        // And a changed one is no session.
        String as = onBehalf(session(OWNER), "second@example.com");
        assertEquals(401, call("GET", "/", COMPUTER, as.replaceFirst(".$", as.endsWith("0") ? "1" : "0"), Map.of()).status());

        // Not on behalf of the owner or of somebody unknown, and only when the owner pressed the link.
        for (String who : List.of(ShelfSession.id(OWNER, SECRETS.cookieKey()), "0123456789abcdef", "")) {
            assertEquals(404, lookAs(who, session(OWNER), "/", Map.of()).status());
        }
        for (Map<String, String> notPressed : List.of(Map.of("sec-fetch-site", "cross-site"), Map.of("sec-purpose", "prefetch"))) {
            assertNull(lookAs(second, session(OWNER), "/", notPressed).headers().get("set-cookie"));
        }
        assertEquals(405, call("POST", "/as/" + second, COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
    }

    @Test
    void lookingOnBehalfEndsWithTheSessionTheReaderOrTheOwner() {
        now = now.plus(Duration.ofDays(1));
        String cookie = session(OWNER);
        now = now.plus(Duration.ofDays(30));
        String id = ShelfSession.id(READERS_MAILBOX, SECRETS.cookieKey());
        Response r = lookAs(id, cookie, "/visits", Map.of());
        assertEquals("/visits", r.headers().get("location"));
        for (String elsewhere : List.of("https://example.com", "//example.com", "/logout", "")) {
            assertEquals("/", lookAs(id, cookie, elsewhere, Map.of()).headers().get("location"));
        }
        // The session does not get longer by it.
        assertTrue(r.headers().get("set-cookie").endsWith("; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=" + Duration.ofDays(60).toSeconds()));
        String as = pair(r.headers().get("set-cookie"));
        assertTrue(call("GET", "/", COMPUTER, as, Map.of()).body().contains("class=\"behalf\""));

        // A reader who is not on the list any more: the owner is the owner again.
        config = "{\"heading\": \"Secret heading\", \"people\": [{\"email\": \"owner@example.com\", \"role\": \"owner\"}]}";
        String page = call("GET", "/", COMPUTER, as, Map.of()).body();
        assertFalse(page.contains("class=\"behalf\"") || page.contains("class=\"eyes\""));
        assertTrue(page.contains("Тайная книга"));
        // An owner who is a reader now sees what is theirs, and an owner who is off the list sees nothing.
        config = CONFIG.replace("\"role\": \"owner\"", "\"role\": \"reader\"");
        page = call("GET", "/", COMPUTER, as, Map.of()).body();
        assertTrue(page.contains(name(OWNER) + "</span><span class=\"ways\"><a href=\"/logout\""));
        assertFalse(page.contains("class=\"behalf\"") || page.contains("Тайная книга"));
        config = NOBODY;
        assertEquals(401, call("GET", "/", COMPUTER, as, Map.of()).status());
        config = CONFIG;
        now = now.plus(Duration.ofDays(60));
        assertEquals(401, call("GET", "/", COMPUTER, as, Map.of()).status());
    }

    @Test
    void theOwnerSeesWhichDownloadsAreTheirOwn() {
        config = CONFIG.replace("\"role\": \"owner\"", "\"role\": \"owner\", \"name\": \"Хозяин\"");
        get("/download/101", OWNER);
        now = now.plusSeconds(1);
        get("/download/102", READER);
        String page = get("/", OWNER).body();
        assertTrue(line(page, "101").contains("Хозяин (я) · Mac, Safari") && line(page, "102").contains(">Читатель · Mac, Safari"));
        assertTrue(call("GET", "/history", COMPUTER, session(OWNER) + "; lang=en", Map.of()).body().contains(" · Хозяин (me)"));
        assertTrue(line(get("/", READER).body(), "101").contains(">Хозяин · Mac, Safari"));
        assertFalse(get("/history", READER).body().contains("Хозяин (я)"));
    }

    // ---- the visits

    /** What the page of the visits got: the names, or {@code -} without one, and the days with their numbers. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> visits(String email) throws Exception {
        Matcher data = Pattern.compile(" data-visits=\"([^\"]*)\"").matcher(get("/visits", email).body());
        assertTrue(data.find());
        return LibraryApi.JSON.readValue(data.group(1).replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&amp;", "&"), Map.class);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> days(String email) throws Exception {
        return ((List<Map<String, Object>>) visits(email).get("readers")).stream()
            .collect(Collectors.toMap(r -> String.valueOf(r.get("name")), r -> r.get("days")));
    }

    @Test
    void openingTheListIsAVisitAndNothingElseIs() throws Exception {
        assertNull(visits(READER).get("since"));
        String cookie = session(READER);
        call("HEAD", "/", COMPUTER, cookie, Map.of());
        call("GET", "/", COMPUTER, cookie, Map.of("sec-purpose", "prefetch;prerender"));
        call("GET", "/", COMPUTER, cookie, Map.of("sec-fetch-dest", "empty"));
        call("GET", "/", COMPUTER, null, Map.of());
        call("GET", "/", COMPUTER, session("stranger@example.com"), Map.of());
        for (String path : List.of("/history", "/history/101", "/visits", "/download/999", "/nothing")) {
            get(path, READER);
        }
        assertEquals(Map.of("Читатель (я)", Map.of()), days(READER));

        call("GET", "/", PHONE, cookie, Map.of("sec-fetch-dest", "document"));
        now = now.plusSeconds(1);
        get("/", READER.toLowerCase());
        // Three hours after midnight in London it is still the day before in New York.
        now = Instant.parse("2026-12-28T03:00:00Z");
        get("/", READER);
        now = Instant.parse("2026-12-28T06:00:00Z");
        get("/", READER);
        assertEquals(Map.of("Читатель (я)", Map.of("2026-12-27", 3, "2026-12-28", 1)), days(READER));
        assertEquals("2026-12-27", visits(READER).get("since"));
        assertEquals("2026-12-28", visits(READER).get("today"));
        // The visits are in the table of the downloads, but they are none.
        assertTrue(table.shelf.downloads().isEmpty());
        assertTrue(get("/history", OWNER).body().contains("С полки ещё ничего не скачивали"));
        assertEquals(404, call("POST", "/clear/#visit", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertEquals(404, get("/history/#visit", OWNER).status());

        now = now.plus(Duration.ofDays(92));
        assertEquals(Map.of("Читатель (я)", Map.of()), days(READER));
        assertEquals("2026-12-27", visits(READER).get("since"));
    }

    @Test
    void theVisitsOfTheOwnerAreForTheOwnerOnly() throws Exception {
        config = CONFIG.replace("]}", ", {\"email\": \"nameless@example.com\", \"role\": \"reader\"}, {\"email\": \"gone@example.com\", \"role\": \"reader\", \"name\": \"Ушедший\"}]}");
        get("/", OWNER);
        now = now.plusMillis(1);
        get("/", "gone@example.com");
        now = now.minusMillis(1);
        now = now.plusSeconds(60);
        call("GET", "/", PHONE, session(READER), Map.of());
        config = CONFIG.replace("]}", ", {\"email\": \"nameless@example.com\", \"role\": \"reader\"}]}").replace("\"Читатель\"", "\"O'Reader <b>\"");

        String page = get("/visits", READER).body();
        for (String secret : List.of(OWNER, "nameless@", "gone@", "Ушедший", "iPhone", "<b>\"", "&quot;own&quot;:true")) {
            assertFalse(page.contains(secret), secret);
        }
        List<?> readers = (List<?>) visits(READER).get("readers");
        assertEquals(3, readers.size());
        assertEquals(List.of("O'Reader <b> (я)"), readers.stream().map(r -> ((Map<?, ?>) r).get("name")).filter(n -> n != null).toList());
        assertEquals(1, readers.stream().filter(r -> Boolean.TRUE.equals(((Map<?, ?>) r).get("former"))).count());

        assertEquals(Map.of("O'Reader <b>", Map.of("2026-12-27", 1), "owner@example.com (я)", Map.of("2026-12-27", 1), "nameless@example.com", Map.of(),
            "null", Map.of("2026-12-27", 1)), days(OWNER));
        for (Object r : (List<?>) visits(OWNER).get("readers")) {
            Map<?, ?> reader = (Map<?, ?>) r;
            assertEquals((OWNER + " (я)").equals(reader.get("name")), reader.get("own"));
            if ("O'Reader <b>".equals(reader.get("name"))) {
                assertEquals("iPhone, Safari", reader.get("device"));
                assertEquals("2026-12-27T12:01:00.000Z", reader.get("last"));
            }
        }
    }

    @Test
    void theListLeadsToTheVisitsAndTheSharedCounterDoesNotCountTheOwner() {
        String counter = "<script src=\"https://visits.krm-demo.org/visits.js\"";
        for (String email : List.of(READER, OWNER)) {
            String page = get("/", email).body();
            assertTrue(Pattern.compile("<p class=\"visits\" id=\"visits\"[^>]*><a href=\"/visits\">Посещения полки</a></p>").matcher(page).find());
            assertEquals(email.equals(READER), page.contains(counter));
            assertTrue(get("/history", email).body().contains("<a href=\"/visits\">Посещения</a>"));
        }
        String page = get("/visits", READER).body();
        assertTrue(page.contains("Счёт идёт с 27.12.2026.") && !page.contains("Свои видите только вы"), page);
        String owners = get("/visits", OWNER).body();
        assertTrue(owners.contains("Имена записываются с 27.12.2026: раньше") && owners.contains("Свои видите только вы"), owners);
        String english = call("GET", "/visits", COMPUTER, session(OWNER) + "; lang=en", Map.of()).body();
        assertTrue(english.contains("Names are recorded since Dec 27, 2026: before") && english.contains("<h1>Who visits the shelf</h1>"));
        assertFalse(page.contains(" th:") || page.contains("<th:block"));
        assertEquals(405, call("POST", "/visits", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
    }

    // ---- the page

    @Test
    void everyBookWithAFileIsThereOnce() throws Exception {
        String page = get("/", READER).body();
        assertTrue(page.indexOf("в тумане") < page.indexOf("Мастер и Маргарита"));
        assertEquals(2, page.split("<li ", -1).length - 1);
        assertEquals("1 книга ждёт скачивания", state(page).split(" Остальные")[0]);
        assertTrue(page.contains("Дьявол приезжает в Москву") && page.contains("Ёжик идёт в гости") && !page.contains("Одна строка"));
        assertTrue(page.contains("Отправлена по почте 03.02.2021"));
        assertFalse(page.contains("somebody"));
        assertTrue(page.contains("Ёжик &lt;b&gt;в тумане&lt;/b&gt;"));
        assertTrue(page.contains("src=\"https://books.krm-demo.org/pictures/covers/102/0123456789ab-160.webp\""));
        assertFalse(page.contains("Книга без файла"));
        // Only what is recommended and was not downloaded is shown at first; the script shows the rest.
        assertEquals(List.of("102"), shown(page));
        for (String forTheOwner : List.of("data-path=", "Не рекомендовать")) {
            assertFalse(page.contains(forTheOwner), forTheOwner);
            assertTrue(get("/", OWNER).body().contains(forTheOwner), forTheOwner);
        }
        for (String owners : List.of("Тайная", "Title d1", "Файлы без книги")) {
            assertFalse(page.contains(owners), owners);
            assertTrue(get("/", OWNER).body().contains(owners), owners);
        }
        for (String left : List.of("/*STYLE*/", "/*ICON*/", "/*SCRIPT*/", "<!--", " th:")) {
            assertFalse(page.contains(left), left);
        }
    }

    @Test
    void aBookLeadsToItsPageAtLitresInANewWindow() {
        table.store.merge(Map.of("id", "102", "url", "https://www.litres.ru/book/x/hedgehog-102/"));
        table.store.changed();
        String page = get("/", READER).body();
        assertTrue(line(page, "102").contains("<a href=\"https://www.litres.ru/book/x/hedgehog-102/\" target=\"_blank\" rel=\"noopener noreferrer\""));
        assertFalse(line(page, "101").contains("Открыть на litres"));
    }

    @Test
    void onlyTheListIsCountedAndNoAddressOfItNamesABook() {
        String counter = "<script src=\"https://visits.krm-demo.org/visits.js\"";
        assertTrue(get("/", READER).body().contains(counter));
        assertTrue(get("/", READER).headers().get("content-security-policy").contains("; connect-src 'self' https://visits.krm-demo.org; "));
        assertTrue(get("/", READER).body().contains("<a href=\"https://krm-demo.org/tips.ru.html?from=bookshelf\" target=\"_blank\""));
        assertTrue(get("/", READER).body().contains("<a class=\"me\" href=\"https://krm-demo.org/resume.ru.html\" target=\"_blank\""));
        for (Response r : List.of(get("/history", READER), get("/history/101", OWNER), get("/visits", READER), get("/download/999", READER), call("GET", "/", COMPUTER, null, Map.of()))) {
            assertFalse(r.body().contains("visits.js") || r.body().contains("id=\"visits\""));
        }
    }

    @Test
    void theLastLineNamesTheBuild() {
        assertEquals(" · <a href=\"https://github.com/krm-demo/ai-litres/actions/runs/123\" target=\"_blank\""
            + " rel=\"noopener noreferrer\">Build #45</a> · updated <time datetime=\"2026-12-27T07:50:00Z\">2026-12-27T07:50:00Z</time>",
            Pages.build("{\"number\": \"45\", \"run\": \"123\", \"at\": \"2026-12-27T07:50:00Z\"}", "Build #", "updated"));
        // GitHub writes the file before the tests; a build by hand has none.
        String line = Pages.say(Pages.build(Pages.BUILD, Pages.UPDATED), true);
        String last = "<p id=\"build\"><a href=\"https://books.krm-demo.org/docs\">API</a> · <a href=\"https://github.com/krm-demo/ai-litres\""
            + " target=\"_blank\" rel=\"noopener noreferrer\">GitHub</a>" + line + "</p>";
        assertTrue(get("/", READER).body().contains(last), last);
        assertEquals(line.isEmpty(), getClass().getResource("/build.json") == null);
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
        assertTrue(call("GET", "/", COMPUTER, "skin=<x>", Map.of()).body().contains("<html lang=\"ru\">"));
        // Each page has the switches of the header, the sign-in page too.
        for (String language : List.of("", "; lang=en")) {
            for (Map.Entry<Response, Integer> r : Map.of(call("GET", "/", COMPUTER, session(READER) + language, Map.of()), 2,
                call("GET", "/history/101", COMPUTER, session(OWNER) + language, Map.of()), 2,
                call("GET", "/visits", COMPUTER, session(OWNER) + language, Map.of()), 2,
                call("GET", "/", COMPUTER, "a=b" + language, Map.of()), 1).entrySet()) {
                List<String> scripts = Pattern.compile("<script>(.*?)</script>", Pattern.DOTALL).matcher(r.getKey().body()).results()
                    .map(m -> m.group(1)).toList();
                assertEquals(r.getValue(), scripts.size());
                assertTrue(scripts.getFirst().contains("skin-switch") && scripts.getFirst().contains("lang-switch"));
                for (String script : scripts) {
                    assertTrue(r.getKey().headers().get("content-security-policy").contains(Pages.source(script)));
                }
            }
        }
    }

    @Test
    void thePagesSpeakRussianUntilTheReaderChoosesEnglish() {
        get("/download/102", READER);
        String reader = session(READER);
        String owner = session(OWNER);
        String russian = call("GET", "/", COMPUTER, owner + "; lang=ru", Map.of("accept-language", "en-US")).body();
        assertEquals(russian, call("GET", "/", COMPUTER, owner, Map.of("accept-language", "en-US")).body());
        assertTrue(russian.contains("<html lang=\"ru\">") && russian.contains(">Выйти</span></a>") && russian.contains(">Книги</a>"));
        String english = call("GET", "/", COMPUTER, owner + "; lang=en", Map.of()).body();
        assertTrue(english.contains("<html lang=\"en\">") && english.contains(">Sign out</span></a>") && english.contains(">Books</a>"));
        assertEquals("1 book to download Last download: Читатель, Dec 27, 2026, 7:00 AM All downloads", state(english));
        assertTrue(call("GET", "/history", COMPUTER, owner + "; lang=en", Map.of()).body()
            .contains("All on the shelf: 3 · recommended: 3 · sent by email: 1, the last one on Feb 3, 2021"));
        assertTrue(line(english, "101").contains(">Download again<") && line(english, "101").contains("Sent by email Feb 3, 2021"));
        assertTrue(line(english, "102").contains("✓ Downloaded recently") && line(english, "102").contains(">Dec 27, 2026, 7:00 AM<"));
        assertTrue(english.contains("https://krm-demo.org/tips.en.html?from=bookshelf"));
        assertEquals(order(russian), order(english));
        assertEquals(shown(russian), shown(english));
        // A review stands in the chosen language, as far as there is one.
        assertTrue(line(english, "101").contains("Дьявол приезжает в Москву"));
        table.store.merge(Map.of("id", "101", "review_en", "The devil comes to Moscow"));
        table.store.changed();
        assertTrue(line(call("GET", "/", COMPUTER, reader + "; lang=en", Map.of()).body(), "101").contains("The devil comes to Moscow"));
        assertTrue(line(get("/", READER).body(), "101").contains("Дьявол приезжает в Москву"));

        String history = call("GET", "/history/102", COMPUTER, owner + "; lang=en", Map.of()).body();
        assertTrue(history.contains("<a href=\"/history\">Downloads</a>") && history.contains(">Dec 27, 2026, 7:00 AM<"));
        assertTrue(call("GET", "/", COMPUTER, "lang=en", Map.of()).body().contains("Sign in with Google"));
        assertTrue(call("GET", "/download/999", COMPUTER, reader + "; lang=en", Map.of()).body().contains("There is no such book on the shelf."));
        for (String page : List.of(russian, english, history, get("/history/102", OWNER).body(), get("/visits", OWNER).body(), get("/nothing", READER).body())) {
            assertFalse(page.contains("{{") || page.contains("/*COMMON*/"), page);
        }
        // Only what the readers and the books say stays Russian.
        String words = Pattern.compile("<script>.*?</script>|<style>.*?</style>|<ol.*</ol>|<details.*</details>", Pattern.DOTALL).matcher(english).replaceAll("").replace("Читатель", "");
        assertFalse(Pattern.compile("[а-яё]", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(words).find(), words);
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
        assertTrue(line(page, "101").contains("✓ Недавно скачана") && !line(page, "102").contains("Недавно"));
        // The table of the books, with the marks of sent ones, stays as it was.
        assertEquals(version, table.store.version());
        assertEquals(2, ((List<?>) table.store.get("101").orElseThrow().get("sent")).size());
    }

    @Test
    void theOrderIsThatOfThePublicSite() {
        table.store.merge(Map.of("id", "102", "purchased_at", "2026-01-01T00:00:00"));
        table.store.merge(Map.of("id", "101", "purchased_at", "2026-12-01T00:00:00"));
        Map<String, Map<String, Object>> more = Map.of(
            "111", Map.of("purchased_at", "2026-06-01T10:00:00", "on_sale_at", "2020-01-01T00:00:00"),
            "112", Map.of("purchased_at", "2026-06-01T10:00:00", "publication_date", "2021-01-01"),
            "113", Map.of("purchased_at", "2026-06-01T10:00:00", "publication_date", "2021-01-01", "date_written_at", "1990-01-01"),
            "114", Map.of("purchased_at", "2026-06-01T10:00:00", "publication_date", "2021-01-01", "date_written_at", "-0050-01-01"),
            "115", Map.of("purchased_at", "2026-11-01T10:00:00", "recommended", false),
            "116", Map.of());
        more.forEach((id, fields) -> {
            book(id, "Книга " + id, true, fields);
            file("f" + id, id, "2020-01-01T00:00:00Z", id + ".prc");
        });
        table.store.changed();
        String page = get("/", READER).body();
        // 101 was sent by email, 115 is not recommended: that hides them at first, and moves nothing.
        assertEquals(List.of("101", "115", "113", "114", "112", "111", "102", "116"), order(page));
        List<String> all = new Library(table.store, table.reviews, table.authors, () -> now)
            .list(Caller.ANONYMOUS, Library.Filter.NONE, 0, 100)
            .books().stream().map(b -> (String) b.get("id")).filter(id -> !id.equals("104")).toList();
        assertEquals(all, order(page));
        assertEquals(List.of("113", "114", "112", "111", "102", "116"), shown(page));
        assertTrue(state(page).startsWith("6 книг ждут скачивания "), state(page));
        assertTrue(get("/history", READER).body().contains("Всего на полке: 8 · рекомендовано: 7 · отправлено по почте: 1, последняя 03.02.2021"));
        assertTrue(line(get("/", OWNER).body(), "111").contains("Куплена 01.06.2026"));
        assertFalse(page.contains("Куплена"));
    }

    @Test
    void onlyARecommendedBookThatNobodyTookHasTheLoudButton() {
        table.store.update("102", Map.of("recommended", false), Set.of());
        book("105", "Новая", true, Map.of());
        file("e1", "105", "2026-05-05T00:00:00Z", "New.prc");
        table.store.changed();
        String page = get("/", READER).body();
        assertTrue(line(page, "105").contains("<a class=\"open\" href=\"/download/105\"") && line(page, "105").contains(">Скачать<"));
        assertTrue(line(page, "101").contains("<a class=\"again\" href=\"/download/101\"") && line(page, "101").contains(">Скачать ещё раз<"));
        assertTrue(line(page, "102").contains("<a class=\"again\" href=\"/download/102\"") && line(page, "102").contains(">Всё равно скачать<"));
        assertEquals(1, page.split("class=\"open\"", -1).length - 1);
    }

    @Test
    void aDownloadMovesNoBookAndHidesItAfterADay() {
        book("105", "Новая", true, Map.of("purchased_at", "2026-12-01T00:00:00"));
        file("e1", "105", "2026-05-05T00:00:00Z", "New.prc");
        table.store.changed();
        assertEquals(List.of("105", "102", "101"), order(get("/", READER).body()));
        get("/download/105", READER);
        get("/download/101", READER);
        String page = get("/", OWNER).body();
        assertEquals(List.of("105", "103", "102", "101"), order(page));
        assertEquals(List.of("105", "102", "101"), order(get("/", READER).body()));
        // Also the one that was sent long ago is shown again.
        assertEquals(List.of("105", "102", "101"), shown(get("/", READER).body()));
        assertTrue(line(page, "105").contains("✓ Недавно скачана") && line(page, "105").contains(">Скачать ещё раз<"));
        assertTrue(line(page, "105").contains("Читатель · Mac, Safari"));
        assertTrue(get("/", READER).body().contains("<b>1</b>"));

        now = now.plus(Duration.ofDays(1));
        page = get("/", READER).body();
        assertEquals(List.of("105", "102", "101"), order(page));
        assertEquals(List.of("102"), shown(page));
        assertTrue(line(page, "105").contains("✓ Скачана"));
    }

    @Test
    void aReaderWithoutANameIsKnownToTheOwnerOnly() {
        get("/download/101", OWNER);
        assertTrue(line(get("/", OWNER).body(), "101").contains(OWNER + " (я) · Mac, Safari"));
        String page = get("/", READER).body();
        assertTrue(line(page, "101").contains(">Mac, Safari<"));
        for (String secret : List.of(OWNER, "203.0.113.7", "id-of-", "Mozilla")) {
            assertFalse(page.contains(secret), secret);
        }
    }

    @Test
    void theOwnerRecommendsABookAndNothingElseOfItChanges() {
        get("/", OWNER);
        Map<String, Object> before = table.store.get("102").orElseThrow();
        for (var refused : Map.of(READER, SITE, OWNER, "https://example.com").entrySet()) {
            assertEquals(403, call("POST", "/unrecommend/102", COMPUTER, session(refused.getKey()), Map.of("origin", refused.getValue())).status());
        }
        assertEquals(405, get("/unrecommend/102", OWNER).status());
        assertEquals(before, table.store.get("102").orElseThrow());
        String version = table.store.version();

        assertEquals(204, call("POST", "/unrecommend/102", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        Map<String, Object> after = new HashMap<>(table.store.get("102").orElseThrow());
        assertEquals(false, after.remove("recommended"));
        assertEquals(before, after);
        assertFalse(version.equals(table.store.version()));
        assertTrue(line(get("/", READER).body(), "102").contains(">Всё равно скачать<"));
        assertTrue(line(get("/", OWNER).body(), "102").contains("data-path=\"/recommend/102\""));

        assertEquals(204, call("POST", "/recommend/102", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertTrue(line(get("/", READER).body(), "102").contains(">Скачать<"));
        // A change from elsewhere, past this copy, is seen too.
        table.store.update("102", Map.of("recommended", false), Set.of());
        table.store.changed();
        assertEquals(204, call("POST", "/unrecommend/101", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertTrue(line(get("/", READER).body(), "102").contains(">Всё равно скачать<"));
        assertEquals(404, call("POST", "/recommend/999", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertTrue(table.store.get("999").isEmpty());
    }

    @Test
    void theScriptGetsTheLinkWithoutLeavingThePage() throws Exception {
        Response r = call("GET", "/download/102", COMPUTER, session(READER), Map.of("accept", "application/json"));
        assertEquals(200, r.status());
        assertEquals("https://bucket.example.com/books/b1.mobi#Ёжик в тумане.prc", LibraryApi.JSON.readTree(r.body()).get("link").asText());
        assertEquals(1, downloads().size());
        assertTrue(get("/", READER).headers().get("content-security-policy").contains("; frame-src https://*.s3.us-east-1.amazonaws.com "));
    }

    @Test
    void theHistoryOfABookKeepsEveryDownload() {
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

        now = now.plusSeconds(60);
        get("/download/102", READER);
        String page = get("/history/102", OWNER).body();
        assertEquals(4, page.split("203\\.0\\.113\\.7", -1).length - 1, page);
        assertTrue(page.contains("</time> · Читатель") && page.contains(">Mac, Safari · 203.0.113.7<") && page.contains(">iPhone, Safari · 203.0.113.7<"), page);
        assertEquals(1, page.split("с телефона или планшета, без отметки", -1).length - 1);
        assertTrue(page.indexOf("27.12.2026, 07:02") < page.indexOf("27.12.2026, 07:00"));
        assertTrue(page.contains("Ёжик &lt;b&gt;в тумане&lt;/b&gt;") && page.contains("&lt;b&gt;xxx") && page.contains(READER));
        assertFalse(page.contains("Мастер") || page.contains(" th:") || page.contains("<!--"));

        assertTrue(get("/history/103", OWNER).body().contains("Эту книгу ещё не скачивали"));
        assertFalse(get("/history/103", OWNER).body().contains("/clear/"));
        for (String path : List.of("/history/999", "/history/")) {
            assertEquals(404, get(path, OWNER).status());
        }
        assertTrue(get("/", OWNER).body().contains("href=\"/history/102\""));
        assertFalse(get("/", OWNER).body().contains("href=\"/history/103\""));
    }

    @Test
    void theReadersSeeInTheHistoryOnlyWhenAndWho() {
        get("/download/102", READER);
        now = now.plusSeconds(60);
        get("/download/103", OWNER);
        now = now.plusSeconds(60);
        call("GET", "/download/101", PHONE, session(OWNER), Map.of());
        now = now.plusSeconds(60);
        get("/download/102", OWNER);
        String all = get("/history", READER).body();
        // The last downloaded book first, a hidden one not at all, and an account without a name stays unknown.
        assertTrue(all.indexOf("в тумане") < all.indexOf("Мастер") && all.contains(">27.12.2026, 07:00</time> · Читатель"), all);
        assertEquals(3, all.split("<time ", -1).length - 1);
        assertEquals(1, all.split(" · без отметки<", -1).length - 1);
        String one = get("/history/102", READER).body();
        assertEquals(2, one.split("<time ", -1).length - 1);
        String list = get("/", READER).body();
        assertTrue(line(list, "102").contains("href=\"/history/102\""));
        assertEquals("0 книг ждут скачивания Последнее скачивание: 27.12.2026, 07:03 Все скачивания", state(list));
        for (String page : List.of(all, one, list)) {
            assertTrue(page.contains("<a href=\"/history\"><svg ") && page.contains("</svg>Скачивания</a>"));
            for (String secret : List.of("Тайная", OWNER, "203.0.113.7", "id-of-", "Mozilla", "iPhone", "/clear/", "class=\"change\"")) {
                assertFalse(page.contains(secret), secret);
            }
        }
        for (String path : List.of("/history/103", "/history/999", "/history/")) {
            Response r = get(path, READER);
            assertEquals(404, r.status(), path);
            noBooks(r);
        }
        for (String id : List.of("101", "102", "103")) {
            assertEquals(403, call("POST", "/clear/" + id, COMPUTER, session(READER), Map.of("origin", SITE)).status());
        }
        assertEquals(405, call("POST", "/history", COMPUTER, session(READER), Map.of("origin", SITE)).status());
        assertEquals(4, downloads().size());

        String owners = get("/history", OWNER).body();
        assertTrue(owners.contains("Тайная") && owners.contains(">iPhone, Safari · 203.0.113.7<"));
        for (String id : List.of("101", "102", "103")) {
            assertTrue(owners.contains("data-path=\"/clear/" + id + "\""));
        }
        // Nobody who has not signed in is led there.
        assertFalse(call("GET", "/", COMPUTER, null, Map.of()).body().contains("/history"));
    }

    @Test
    void theDrawingStandsOnTheListOnlyAndIsSilent() {
        String drawing = "<svg class=\"reader\"";
        String page = get("/", READER).body();
        assertTrue(page.contains(drawing) && page.contains("viewBox=\"0 0 520 132\" aria-hidden=\"true\""));
        assertFalse(page.contains("<!--READER-->"));
        assertFalse(get("/history", READER).body().contains(drawing));
        assertFalse(call("GET", "/", COMPUTER, null, Map.of()).body().contains(drawing));
    }

    @Test
    void theTopSaysHowManyBooksWaitAndWhoDownloadedLast() {
        String page = get("/", READER).body();
        assertEquals("1 книга ждёт скачивания Остальные отправлены по почте, последняя 03.02.2021 Все скачивания", state(page));
        assertTrue(get("/history", READER).body().contains("С полки ещё ничего не скачивали"));
        // From a phone there is no mark, so the book still waits.
        call("GET", "/download/102", PHONE, session(READER), Map.of());
        assertEquals(state(page), state(get("/", READER).body()));

        get("/download/102", READER);
        page = get("/", READER).body();
        assertEquals("0 книг ждут скачивания Последнее скачивание: Читатель (я), 27.12.2026, 07:00 Все скачивания", state(page));
        assertTrue(page.contains("class=\"zero\""));

        now = now.plus(Duration.ofDays(1));
        page = get("/", READER).body();
        assertEquals("✓ Всё рекомендованное уже скачано, приятного чтения! Последнее скачивание: Читатель (я), 27.12.2026, 07:00 Все скачивания", state(page));
        assertTrue(page.contains("class=\"calm\""));

        // The history is cleared: nobody is named, and the book waits again.
        assertEquals(204, call("POST", "/clear/102", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertEquals("1 книга ждёт скачивания Остальные отправлены по почте, последняя 03.02.2021 Все скачивания", state(get("/", READER).body()));

        // A new book ends the calm.
        table.store.merge(Map.of("id", "102", "sent", List.of(Map.of("to", "somebody", "date", "2026-12-20"))));
        table.store.changed();
        assertEquals("✓ Всё рекомендованное уже скачано, приятного чтения! Все отправлены по почте, последняя 20.12.2026 Все скачивания",
            state(get("/", READER).body()));
        book("105", "Новая", true, Map.of());
        file("e1", "105", "2026-05-05T00:00:00Z", "New.prc");
        table.store.changed();
        assertTrue(state(get("/", READER).body()).startsWith("1 книга ждёт"));
    }

    @Test
    void theWordsFitTheNumber() {
        Pages.Format russian = new Pages.Format(true);
        for (int n : List.of(1, 21, 101)) {
            assertEquals("книга ждёт скачивания", russian.waiting(n));
        }
        for (int n : List.of(2, 4, 22, 134)) {
            assertEquals("книги ждут скачивания", russian.waiting(n));
        }
        for (int n : List.of(0, 5, 9, 11, 12, 14, 20, 111)) {
            assertEquals("книг ждут скачивания", russian.waiting(n));
        }
        assertEquals("book to download", new Pages.Format(false).waiting(1));
        assertEquals("books to download", new Pages.Format(false).waiting(0));
    }

    @Test
    void aPhoneGetsTheFileButLeavesNoMark() {
        Response r = call("GET", "/download/102", PHONE, session(READER), Map.of());
        assertEquals("https://bucket.example.com/books/b1.mobi#Ёжик в тумане.prc", r.headers().get("location"));
        assertEquals(false, table.shelf.downloads("102").getFirst().get("computer"));
        assertFalse(get("/", OWNER).body().contains("скачана <"));
        String page = call("GET", "/", PHONE, session(READER), Map.of()).body();
        assertTrue(page.contains("отметка о скачивании не появится") && page.contains("<span id=\"model\">iPhone, Safari</span>"));
        assertTrue(page.contains(" width=\"12\"") && page.contains("data-computer=\"false\""));
        assertFalse(page.contains(" th:"));
        assertTrue(call("GET", "/", TABLET, session(READER), Map.of()).body().contains(" width=\"18\""));
        assertFalse(call("GET", "/", "Unknown Mobile", session(READER), Map.of()).body().contains("id=\"model\""));
        assertFalse(get("/", READER).body().contains("отметка о скачивании не появится"));
    }

    @Test
    void theHelpInTheMenuIsForThoseWhoSignedIn() {
        for (String path : List.of("/", "/history", "/history/102")) {
            String computer = get(path, READER).body();
            assertTrue(computer.contains("id=\"help\"") && computer.contains("папку documents") && computer.contains(">Mac, Safari<"), path);
            String phone = call("GET", path, PHONE, session(READER), Map.of()).body();
            assertTrue(phone.contains("отметка о скачивании не появится") && phone.contains(">iPhone, Safari<"), path);
            assertFalse(phone.contains("папку documents") || phone.contains(" th:") || phone.contains("th:block"), path);
        }
        assertFalse(call("GET", "/", PHONE, null, Map.of()).body().contains("id=\"help\""));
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
    void onlyTheOwnerClearsTheHistoryOfABookAndOnlyOnTheShelf() {
        get("/download/101", READER);
        now = now.plusSeconds(1);
        get("/download/101", READER);
        get("/download/102", READER);
        assertTrue(line(get("/", OWNER).body(), "101").contains("data-path=\"/clear/101\""));
        assertTrue(line(get("/", OWNER).body(), "101").contains("Она отправлена по почте"));
        assertFalse(line(get("/", OWNER).body(), "102").contains("Она отправлена по почте"));
        assertEquals(403, call("POST", "/clear/101", COMPUTER, session(READER), Map.of("origin", SITE)).status());
        assertEquals(403, call("POST", "/clear/101", COMPUTER, session(OWNER), Map.of("origin", "https://example.com")).status());
        assertEquals(403, call("POST", "/clear/101", COMPUTER, session(OWNER), Map.of()).status());
        assertEquals(405, get("/clear/101", OWNER).status());
        assertEquals(3, table.shelf.downloads().size());
        assertEquals(204, call("POST", "/clear/101", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertEquals(List.of("102 2026-12-27T12:00:01.000Z"), downloads());
        String page = get("/", OWNER).body();
        assertFalse(line(page, "101").contains("Недавно") || line(page, "101").contains("/clear/"));
        assertTrue(line(page, "101").contains(">Скачать ещё раз<") && line(page, "101").contains("Отправлена по почте"));
        assertEquals(204, call("POST", "/clear/102", COMPUTER, session(OWNER), Map.of("origin", SITE)).status());
        assertTrue(line(get("/", OWNER).body(), "102").contains(">Скачать<"));
    }

    @Test
    void devicesInPlainWords() {
        assertEquals("Mac, Safari", Shelf.device(COMPUTER));
        assertEquals("iPhone, Safari", Shelf.device(PHONE));
        String chrome = " AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36";
        assertEquals("Windows, Chrome", Shelf.device("Mozilla/5.0 (Windows NT 10.0; Win64; x64)" + chrome));
        assertEquals("Windows, Edge", Shelf.device("Mozilla/5.0 (Windows NT 10.0; Win64; x64)" + chrome + " Edg/143.0.0.0"));
        assertEquals("Android, Chrome", Shelf.device("Mozilla/5.0 (Linux; Android 15; SM-X710)" + chrome));
        assertEquals("Linux, Firefox", Shelf.device("Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0"));
        assertEquals("Android, Samsung Internet", Shelf.device("Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) SamsungBrowser/29.0 Chrome/136.0.0.0 Mobile Safari/537.36"));
        assertEquals("iPhone, Chrome", Shelf.device(PHONE.replace("Version/18.1", "CriOS/143.0.0.0")));
        assertEquals("iPhone, Firefox", Shelf.device(PHONE.replace("Version/18.1", "FxiOS/146.0")));
        assertNull(Shelf.device("curl/8"));
    }

    @Test
    void aPhoneAndATabletGetTheirOwnIcon() {
        assertEquals(new ShelfPages.Device(true, false, "Mac, Safari"), ShelfSite.device(Map.of("user-agent", COMPUTER)));
        assertEquals(new ShelfPages.Device(false, false, "iPhone, Safari"), ShelfSite.device(Map.of("user-agent", PHONE)));
        assertEquals(new ShelfPages.Device(false, true, "iPad, Safari"),
            ShelfSite.device(Map.of("user-agent", PHONE.replace("iPhone", "iPad"))));
        assertEquals(new ShelfPages.Device(false, true, "Android, Chrome"), ShelfSite.device(Map.of("user-agent", TABLET)));
        assertEquals(new ShelfPages.Device(false, false, "Android, Chrome"),
            ShelfSite.device(Map.of("user-agent", TABLET.replace("Safari", "Mobile Safari"))));
        assertFalse(ShelfSite.device(Map.of("user-agent", TABLET, "sec-ch-ua-mobile", "?1")).tablet());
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
            assertTrue(link.startsWith("https://files.s3.") && link.matches("https://files\\.s3\\.(us-east-1\\.)?amazonaws\\.com/.*"), link);
            assertTrue(link.contains("attachment; filename=\"__ 1.prc\"; filename*=UTF-8''%D0%81%D0%B6%201.prc"), link);
        }
    }

    @Test
    void theExampleOfTheConfigurationIsValid() throws Exception {
        ShelfConfig example = ShelfConfig.parse(Files.readString(Path.of("infra/bookshelf.example.json")));
        assertEquals(Set.of(ShelfConfig.Role.OWNER, ShelfConfig.Role.READER),
            example.people().values().stream().map(ShelfConfig.Person::role).collect(Collectors.toSet()));
        assertTrue(example.people().keySet().stream().allMatch(e -> e.endsWith("@example.com")));
        assertTrue(ShelfConfig.parse(CONFIG).role(READER.replace("@gmail", "+kindle@googlemail")).isPresent());
        assertTrue(ShelfConfig.parse(CONFIG).role("owner+x@example.com").isEmpty());
    }
}
