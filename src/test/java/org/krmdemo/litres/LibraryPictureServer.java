package org.krmdemo.litres;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.sun.net.httpserver.HttpServer;

/** Not for main: the public site with invented books, for pictures in GitHub Actions. */
final class LibraryPictureServer {
    private static final String[] TITLES = {"The Lighthouse That Slept", "Seven Teapots", "Letters to a Snowman", "A Map of Lost Umbrellas",
        "The Clockmaker's Holiday", "Night Train to Nowhere", "The Quiet Volcano", "Eleven Winters", "The Baker of Moon Street",
        "Salt and Lanterns", "The Last Tram Home", "Paper Boats", "The Gardener's Riddle", "Under the Copper Bridge", "A Whale in the Attic",
        "The Tuesday Orchestra", "Rain over Marble Hill", "The Borrowed Island"};

    public static void main(String... args) throws Exception {
        LocalTable table = new LocalTable();
        LibraryApi api = new LibraryApi(new Library(table.store, table.reviews, table.authors, Instant::now),
            new OwnerKey(HexFormat.of().formatHex(OwnerKey.hash("local"))), TreeMap::new);
        List<Map<String, Object>> books = new ArrayList<>();
        for (int i = 0; i < 54; i++) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("id", "b" + i);
            b.put("title", TITLES[i % 18] + (i < 18 ? "" : ", part " + (i / 18 + 1)));
            b.put("authors", List.of(i % 3 == 0 ? "Max Nobody" : i % 3 == 1 ? "Ida Invented" : "Otto Example"));
            b.put("date_written_at", (2025 - i % 30) + "-01-01");
            b.put("purchased_at", Instant.parse("2026-12-20T10:00:00Z").minusSeconds(i * 2000000L).toString().substring(0, 19));
            b.put("rating_avg", 4 + (i * 7 % 10) / 10.0);
            b.put("rating_count", 100 + i * 37);
            b.put("is_public", true);
            b.put("gist", "An invented story about small wonders, a long road and a kettle that never boils");
            b.put("cover", Map.of("path", "/pictures/covers/b" + i + "/0123456789ab", "widths", List.of(160, 320), "width", 320, "height", 480));
            if (i % 3 == 1) {
                b.put("my_review", new String[] {"Read it in two evenings. The kettle is the best character, and the last page is worth the whole road.",
                    "Slow at first, then impossible to put down.\nThe middle could lose thirty pages, but the ending pays for all of them, and I did not guess it. I will read the next one too.",
                    "A pleasant book for a train.", "The author knows a lot about small towns and even more about tea. The plot is thin, the people are alive, and that is what I came for.\n\nThe second half repeats the first one a little. Still, the scene at the market, the letter in the clock and the long walk home are among the best things I read this year. Four stars and a cup of something warm."}[i / 3 % 4]);
                b.put("my_rating", 3 + i % 2 + i % 5 / 4);
                b.put("my_reviewed_at", Instant.parse("2026-10-03T10:00:00Z").minusSeconds((i * 11 % 54) * 2400000L).toString().substring(0, 19));
            }
            books.add(b);
        }
        var saved = api.handle(new LibraryApi.Request("POST", "/api/v1/books/import", Map.of("content-type", "application/json", "authorization", "Bearer local"),
            Map.of(), LibraryApi.JSON.writeValueAsString(books)));
        System.out.println(saved.body());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8090), 0);
        server.createContext("/", x -> {
            Map<String, String> headers = new HashMap<>();
            x.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), v.get(0)));
            Map<String, String> query = new HashMap<>();
            String raw = x.getRequestURI().getRawQuery();
            for (String pair : raw == null || raw.isEmpty() ? new String[0] : raw.split("&")) {
                String[] kv = pair.split("=", 2);
                query.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), kv.length < 2 ? "" : URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
            }
            var r = api.handle(new LibraryApi.Request(x.getRequestMethod(), x.getRequestURI().getRawPath(), headers, query, null));
            r.headers().forEach((k, v) -> x.getResponseHeaders().set(k, v));
            byte[] body = r.body().getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(r.status(), body.length == 0 ? -1 : body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.createContext("/pictures/", x -> {
            int n = Integer.parseInt(x.getRequestURI().getPath().replaceFirst(".*/b(\\d+)/.*", "$1"));
            String[] words = TITLES[n % 18].split(" ");
            StringBuilder svg = new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' width='320' height='480'><rect width='320' height='480' fill='hsl("
                + n * 47 % 360 + ",40%,38%)'/><circle cx='160' cy='350' r='70' fill='hsl(" + (n * 47 + 40) % 360 + ",60%,70%)'/>");
            for (int i = 0; i < words.length; i++) {
                svg.append("<text x='160' y='").append(70 + i * 48).append("' font-size='40' font-family='serif' fill='#fff' text-anchor='middle'>")
                    .append(words[i].replace("'", "&apos;")).append("</text>");
            }
            byte[] body = svg.append("</svg>").toString().getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("content-type", "image/svg+xml");
            x.sendResponseHeaders(200, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
        System.out.println("ready");
    }
}
