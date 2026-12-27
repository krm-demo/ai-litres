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
        Map<String, ShelfSiteTest> shelves = Map.of("wait", shelf("wait"), "calm", shelf("calm"), "zero", shelf("zero"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8090), 0);
        server.createContext("/", x -> {
            Map<String, String> h = new HashMap<>();
            x.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(Locale.ROOT), v.get(0)));
            String cookie = h.getOrDefault("cookie", "");
            ShelfSiteTest t = shelves.get(cookie.contains("calm=1") ? "calm" : cookie.contains("zero=1") ? "zero" : "wait");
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

    private static ShelfSiteTest shelf(String kind) throws Exception {
        ShelfSiteTest t = new ShelfSiteTest();
        t.setUp();
        t.config = "{\"heading\": \"Книги на долгие вечера\", \"heading_en\": \"Books for long evenings\", \"people\": ["
            + "{\"email\": \"invented.reader@example.com\", \"role\": \"owner\", \"name\": \"Читатель\"},"
            + "{\"email\": \"theinventedreaderofthisclosedshelf@gmail.com\", \"role\": \"reader\"}]}";
        String[] titles = {"Маяк на краю залива", "Поезд до станции Зима", "Чай с вареньем", "Старый дом у реки", "Письма из Одессы"};
        for (int i = 1; i <= 5; i++) {
            Map<String, Object> more = new HashMap<>(Map.of("recommended", true, "purchased_at", "2026-12-0" + i,
                "review_ru", "Короткий выдуманный отзыв о книге, которой нет: герой едет к морю, знакомится с соседями и по дороге меняет все свои планы.",
                "review_en", "A short invented review of a book that does not exist: the hero travels to the sea, meets the neighbours and changes every plan.",
                "cover", Map.of("path", "/pictures/covers/20" + i + "/0123456789ab", "widths", java.util.List.of(160, 320), "width", 640, "height", 900)));
            if (kind.equals("calm")) more.put("sent", java.util.List.of(Map.of("to", "somebody", "date", "2026-10-24")));
            t.book("20" + i, titles[i - 1], true, more);
            t.file("e" + i, "20" + i, "2025-01-01T00:00:00Z", "Book.prc");
        }
        for (String id : java.util.List.of("101", "102")) {
            t.table.store.merge(Map.of("id", id, "sent", java.util.List.of(Map.of("to", "somebody", "date", "2026-10-24"))));
        }
        t.table.store.changed();
        if (kind.equals("zero")) for (int i = 1; i <= 5; i++) t.get("/download/20" + i, "invented.reader@example.com");
        return t;
    }
}
