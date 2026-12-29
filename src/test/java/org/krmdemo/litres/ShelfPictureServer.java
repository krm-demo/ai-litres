package org.krmdemo.litres;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import com.sun.net.httpserver.HttpServer;

/** Not for main: the visits of invented readers, for pictures in GitHub Actions. */
final class ShelfPictureServer {
    public static void main(String... args) throws Exception {
        ShelfSiteTest t = new ShelfSiteTest();
        t.setUp();
        t.config = "{\"heading\": \"Выдуманный заголовок\", \"heading_en\": \"Invented heading\", \"people\": ["
            + "{\"email\": \"owner@example.com\", \"role\": \"owner\", \"name\": \"Борис\"},"
            + "{\"email\": \"a@example.com\", \"role\": \"reader\", \"name\": \"Аня\"},"
            + "{\"email\": \"v@example.com\", \"role\": \"reader\", \"name\": \"Вера\"},"
            + "{\"email\": \"g@example.com\", \"role\": \"reader\", \"name\": \"Глеб\"},"
            + "{\"email\": \"d@example.com\", \"role\": \"reader\", \"name\": \"Дина\"}]}";
        Random random = new Random(7);
        Instant start = Instant.parse("2026-12-29T15:00:00Z");
        String[] who = {"owner@example.com", "a@example.com", "v@example.com", "g@example.com"};
        int[] often = {4, 3, 2, 1};
        for (int day = 0; day < 17; day++) {
            for (int i = 0; i < 4; i++) {
                for (int n = random.nextInt(often[i] + 1); n > 0; n--) {
                    t.now = start.plus(Duration.ofDays(day)).plusSeconds(random.nextInt(30000));
                    t.call("GET", "/", i % 2 == 1 ? ShelfSiteTest.PHONE : ShelfSiteTest.COMPUTER, t.session(who[i]), Map.of());
                }
            }
        }
        t.now = Instant.parse("2027-01-14T23:59:00Z");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8090), 0);
        server.createContext("/", x -> {
            try {
                Map<String, String> h = new HashMap<>();
                x.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(Locale.ROOT), v.get(0)));
                String cookies = h.getOrDefault("cookie", "");
                h.put("x-viewer-ip", "203.0.113.7");
                h.put("sec-fetch-dest", "empty");
                h.put("cookie", cookies + "; " + t.session(cookies.contains("as=owner") ? "owner@example.com" : "a@example.com"));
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
        server.start();
        System.out.println("ready");
    }
}
