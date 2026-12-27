package org.krmdemo.litres;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.sun.net.httpserver.HttpServer;

/** Not for main: the shelf with invented books for pictures in GitHub Actions. */
final class ShelfPictureServer {

    public static void main(String... args) throws Exception {
        ShelfSiteTest t = new ShelfSiteTest();
        t.setUp();
        t.config = "{\"heading\": \"Выдуманный заголовок\", \"people\": [{\"email\": \"invented.reader@example.com\", \"role\": \"reader\"},"
            + "{\"email\": \"theinventedreaderofthisclosedshelf@gmail.com\", \"role\": \"reader\"}]}";
        for (int i = 201; i < 206; i++) {
            t.book("" + i, "Выдуманная книга номер " + i, true, Map.of("recommended", true, "purchased_at", "2026-12-0" + (i - 200),
                "review_ru", "Короткий выдуманный отзыв о книге, которой нет: герой едет к морю и по дороге меняет свои планы.",
                "review_en", "A short invented review of a book that does not exist: the hero travels to the sea and changes the plans."));
            t.file("e" + i, "" + i, "2025-01-01T00:00:00Z", "Book.prc");
        }
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8090), 0);
        server.createContext("/", x -> {
            Map<String, String> h = new HashMap<>();
            x.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(Locale.ROOT), v.get(0)));
            String cookie = h.getOrDefault("cookie", "");
            h.put("cookie", cookie + "; " + t.session(cookie.contains("long=1") ? ShelfSiteTest.READER : "invented.reader@example.com"));
            var r = t.site.handle(new LibraryApi.Request(x.getRequestMethod(), x.getRequestURI().getRawPath(), h, Map.of(), null));
            r.headers().forEach((k, v) -> x.getResponseHeaders().set(k, v));
            byte[] body = r.body().getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(r.status(), body.length == 0 ? -1 : body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
        System.out.println("ready");
    }
}
