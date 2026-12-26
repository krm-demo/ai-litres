package org.krmdemo.litres;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpServer;

/** The whole API on http://localhost:8080 over DynamoDB Local; the key of the owner is "local". See scripts/local.sh. */
final class LocalServer {

    public static void main(String... args) throws Exception {
        AtomicLong calls = new AtomicLong();
        LocalTable table = new LocalTable();
        LibraryApi api = new LibraryApi(new Library(table.store, table.reviews, Instant::now),
            new OwnerKey(HexFormat.of().formatHex(OwnerKey.hash("local"))),
            () -> new TreeMap<>(Map.of(LocalDate.now(LambdaCalls.ZONE), calls.get())));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8080), 0);
        server.createContext("/", x -> {
            calls.incrementAndGet();
            Map<String, String> headers = new HashMap<>();
            x.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), v.get(0)));
            Map<String, String> query = new HashMap<>();
            String raw = x.getRequestURI().getRawQuery();
            for (String pair : raw == null || raw.isEmpty() ? new String[0] : raw.split("&")) {
                String[] kv = pair.split("=", 2);
                query.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                    kv.length < 2 ? "" : URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
            }
            var r = api.handle(new LibraryApi.Request(x.getRequestMethod(), x.getRequestURI().getRawPath(), headers,
                query, new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            r.headers().forEach((k, v) -> x.getResponseHeaders().set(k, v));
            byte[] body = r.body().getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(r.status(), body.length == 0 ? -1 : body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
        System.out.println("http://localhost:8080 (the key is: local)");
    }
}
