package org.krmdemo.litres;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import com.sun.net.httpserver.HttpServer;

/** Not for main: the shelf of invented readers, for pictures in GitHub Actions. */
final class ShelfPictureServer {
    public static void main(String... args) throws Exception {
        ShelfSiteTest t = new ShelfSiteTest();
        t.setUp();
        t.config = "{\"heading\": \"Книги для выдуманных читателей\", \"heading_en\": \"Books for invented readers\", \"people\": ["
            + "{\"email\": \"boris.the.owner@example.com\", \"role\": \"owner\", \"name\": \"Boris\"},"
            + "{\"email\": \"anna@example.com\", \"role\": \"reader\", \"name\": \"Anna\"},"
            + "{\"email\": \"vera@example.com\", \"role\": \"reader\", \"name\": \"Vera\"},"
            + "{\"email\": \"gleb@example.com\", \"role\": \"reader\", \"name\": \"Gleb\"},"
            + "{\"email\": \"dina@example.com\", \"role\": \"reader\"}]}";
        String[][] books = {{"201", "The Lighthouse That Slept", "A keeper loses a week of nights and goes looking for it"},
            {"202", "Seven Teapots", "A tea shop, seven sisters and one recipe too many"},
            {"203", "Letters to a Snowman", "A boy writes to a friend who never answers in summer"}};
        for (String[] b : books) {
            t.book(b[0], b[1], true, Map.of("review_en", b[2], "review_ru", b[2], "purchased_at", "2026-12-0" + b[0].charAt(2) + "T00:00:00"));
            t.table.store.merge(Map.of("id", b[0], "authors", List.of(b[0].equals("202") ? "Ida Invented" : "Max Nobody")));
            t.file("f" + b[0], b[0], "2026-12-01T00:00:00Z", b[1] + ".prc");
        }
        t.book("204", "The Hidden Present", false, Map.of("review_en", "Not for the other readers yet", "review_ru", "Not for the other readers yet", "purchased_at", "2026-12-20T00:00:00"));
        t.file("f204", "204", "2026-12-01T00:00:00Z", "present.prc");
        t.table.store.merge(Map.of("id", "204", "authors", List.of("Ida Invented")));
        t.table.store.changed();
        Random random = new Random(7);
        Instant start = Instant.parse("2026-12-14T15:00:00Z");
        String[] who = {"boris.the.owner@example.com", "anna@example.com", "vera@example.com", "gleb@example.com"};
        int[] often = {4, 3, 2, 1};
        for (int day = 0; day < 15; day++) {
            for (int i = 0; i < 4; i++) {
                for (int n = random.nextInt(often[i] + 1); n > 0; n--) {
                    t.now = start.plus(Duration.ofDays(day)).plusSeconds(random.nextInt(30000));
                    t.call("GET", "/", i % 2 == 1 ? ShelfSiteTest.PHONE : ShelfSiteTest.COMPUTER, t.session(who[i]), Map.of());
                }
            }
        }
        t.now = Instant.parse("2026-12-28T20:00:00Z");
        t.get("/download/201", "anna@example.com");
        t.now = Instant.parse("2026-12-28T21:00:00Z");
        t.get("/download/202", "boris.the.owner@example.com");
        t.now = Instant.parse("2026-12-29T02:00:00Z");
        String usual = t.config;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8090), 0);
        server.createContext("/", x -> {
            try {
                if (x.getRequestURI().getPath().equals("/empty")) {
                    t.table.shelf.clear("#visit");
                    t.get("/", who[0]);
                }
                Map<String, String> h = new HashMap<>();
                x.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(Locale.ROOT), v.get(0)));
                String cookies = h.getOrDefault("cookie", "");
                h.put("x-viewer-ip", "203.0.113.7");
                boolean shorter = cookies.contains("mail=short");
                boolean longer = cookies.contains("mail=long");
                t.config = usual.replace(who[0], shorter ? "b@example.com" : who[0]).replace(who[1], longer ? "anna.with.a.very.long.invented.address@example.com" : who[1]);
                // The browser has the cookie of the shelf under another name, because this server has no HTTPS.
                h.put("cookie", cookies.contains("pic=") ? cookies.replace("pic=", "__Host-shelf-session=")
                    : cookies + "; " + t.session(cookies.contains("start=owner") ? shorter ? "b@example.com" : who[0] : longer ? "anna.with.a.very.long.invented.address@example.com" : who[1]));
                Map<String, String> query = new HashMap<>();
                if (x.getRequestURI().getQuery() != null) {
                    for (String q : x.getRequestURI().getQuery().split("&")) {
                        query.put(q.split("=")[0], q.split("=", 2)[1]);
                    }
                }
                var r = t.site.handle(new LibraryApi.Request(x.getRequestMethod(), x.getRequestURI().getRawPath(), h, query, null));
                r.headers().forEach((k, v) -> x.getResponseHeaders().set(k, k.equals("set-cookie")
                    ? v.split(";")[0].replace("__Host-shelf-session=", "pic=") + "; Path=/" : v));
                x.getResponseHeaders().remove("strict-transport-security");
                byte[] body = r.body().getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(r.status(), body.length == 0 ? -1 : body.length);
                x.getResponseBody().write(body);
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
            x.close();
        });
        server.start();
        System.out.println("ready");
    }
}
