package org.krmdemo.litres;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpServer;

/** Not for main: the shelf with invented books for pictures in GitHub Actions. The cookies "case" and "as" choose what is shown. */
final class ShelfPictureServer {

    static final Map<String, ShelfSiteTest> CASES = new ConcurrentHashMap<>();
    static final String READER = "invented.reader@example.com";

    static void at(ShelfSiteTest t, String time, String id, String email, String browser) {
        t.now = Instant.parse(time);
        t.call("GET", "/download/" + id, browser, t.session(email), Map.of());
    }

    static ShelfSiteTest make(String name) {
        try {
            ShelfSiteTest t = new ShelfSiteTest();
            t.setUp();
            t.config = "{\"heading\": \"Выдуманный заголовок\", \"people\": [{\"email\": \"" + READER + "\", \"role\": \"reader\", \"name\": \"Аня\"},"
                + "{\"email\": \"owner@example.com\", \"role\": \"owner\", \"name\": \"Борис\"}]}";
            for (int i = 201; i < 209; i++) {
                t.book("" + i, "Выдуманная книга номер " + i, true, Map.of("recommended", true, "purchased_at", "2026-12-0" + (i - 200),
                    "url", "https://www.litres.ru/", "review_ru", "Короткий выдуманный отзыв о книге, которой нет: герой едет к морю и меняет планы.",
                    "review_en", "A short invented review of a book that does not exist: the hero travels to the sea."));
                t.file("e" + i, "" + i, "2025-01-01T00:00:00Z", "Book.prc");
            }
            String day = "2026-12-24T";
            if (name.startsWith("nine")) {
                t.table.store.merge(Map.of("id", "101", "sent", List.of(Map.of("to", "x", "date", "2026-12-20"))));
            }
            if (name.equals("nothing")) {
                t.table.store.update("101", Map.of(), java.util.Set.of("sent"));
            }
            if (name.equals("ninehistory")) {
                at(t, day + "15:04:00Z", "101", READER, ShelfSiteTest.COMPUTER);
                at(t, day + "16:04:00Z", "202", READER, ShelfSiteTest.PHONE);
                at(t, "2026-12-26T21:30:00Z", "101", ShelfSiteTest.OWNER, ShelfSiteTest.COMPUTER);
                at(t, "2026-12-26T21:31:00Z", "103", ShelfSiteTest.OWNER, ShelfSiteTest.COMPUTER);
            }
            if (List.of("one", "calm", "zero").contains(name)) {
                for (int i = 201; i < 209; i++) {
                    at(t, day + "15:0" + (i - 200) + ":00Z", "" + i, READER, ShelfSiteTest.COMPUTER);
                }
            }
            if (List.of("calm", "zero").contains(name)) {
                at(t, name.equals("calm") ? day + "15:20:00Z" : "2026-12-27T19:20:00Z", "102", READER, ShelfSiteTest.COMPUTER);
            }
            t.table.store.changed();
            t.now = Instant.parse("2026-12-27T19:30:00Z").plus(Duration.ofSeconds(1));
            return t;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String cookie(String cookies, String name, String or) {
        Matcher m = Pattern.compile("(?:^|; ?)" + name + "=([^;]*)").matcher(cookies);
        return m.find() ? m.group(1) : or;
    }

    public static void main(String... args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8090), 0);
        server.createContext("/", x -> {
            try {
                Map<String, String> h = new HashMap<>();
                x.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(Locale.ROOT), v.get(0)));
                String cookies = h.getOrDefault("cookie", "");
                ShelfSiteTest t = CASES.computeIfAbsent(cookie(cookies, "case", "nine"), ShelfPictureServer::make);
                h.put("x-viewer-ip", "203.0.113.7");
                if (h.containsKey("origin")) {
                    h.put("origin", ShelfSiteTest.SITE);
                }
                h.put("cookie", cookies + "; " + t.session(cookie(cookies, "as", "reader").equals("owner") ? ShelfSiteTest.OWNER : READER));
                var r = t.site.handle(new LibraryApi.Request(x.getRequestMethod(), x.getRequestURI().getRawPath(), h, Map.of(), null));
                r.headers().forEach((k, v) -> x.getResponseHeaders().set(k, v));
                byte[] body = r.body().getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(r.status(), body.length == 0 ? -1 : body.length);
                x.getResponseBody().write(body);
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
            x.close();
        });
        LocalServer.main();
        server.start();
        System.out.println("ready");
    }
}
