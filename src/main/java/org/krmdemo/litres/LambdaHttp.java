package org.krmdemo.litres;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** HTTP as the function URL of a Lambda speaks it (payload format 2.0): the same for the library and for the shelf. */
final class LambdaHttp {

    /** A shorter answer fits into one or two network packets anyway. */
    private static final int WORTH_PACKING = 2000;

    private LambdaHttp() {
    }

    static Map<String, Object> answer(LibraryApi.Request request, LibraryApi.Response r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("statusCode", r.status());
        Map<String, String> responseHeaders = new LinkedHashMap<>(r.headers());
        String cookie = responseHeaders.remove("set-cookie");
        out.put("headers", responseHeaders);
        if (cookie != null) {
            out.put("cookies", List.of(cookie));
        }
        String body = "HEAD".equals(request.method()) ? "" : r.body();
        if (body.length() >= WORTH_PACKING && request.headers().getOrDefault("accept-encoding", "").contains("gzip")) {
            // CloudFront packs only what it caches, and nothing here is cached.
            responseHeaders.put("content-encoding", "gzip");
            responseHeaders.put("vary", "accept-encoding");
            out.put("isBase64Encoded", true);
            body = Base64.getEncoder().encodeToString(gzip(body));
        }
        out.put("body", body);
        return out;
    }

    private static byte[] gzip(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static LibraryApi.Request request(Map<String, Object> event) {
        Map<String, String> headers = new HashMap<>();
        strings(event.get("headers")).forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), v));
        // Lambda gives cookies as a list of their own.
        if (event.get("cookies") instanceof List<?> cookies) {
            headers.put("cookie", String.join("; ", cookies.stream().map(String::valueOf).toList()));
        }
        String body = event.get("body") instanceof String s ? s : null;
        if (body != null && Boolean.TRUE.equals(event.get("isBase64Encoded"))) {
            body = new String(Base64.getDecoder().decode(body), StandardCharsets.UTF_8);
        }
        return new LibraryApi.Request(method(event), event.get("rawPath") instanceof String p ? p : "/",
            headers, strings(event.get("queryStringParameters")), body);
    }

    private static String method(Map<String, Object> event) {
        if (event.get("requestContext") instanceof Map<?, ?> rc && rc.get("http") instanceof Map<?, ?> http
            && http.get("method") instanceof String m) {
            return m.toUpperCase(Locale.ROOT);
        }
        return "GET";
    }

    private static Map<String, String> strings(Object value) {
        Map<String, String> out = new HashMap<>();
        if (value instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if (k != null && v != null) {
                    out.put(k.toString(), v.toString());
                }
            });
        }
        return out;
    }
}
