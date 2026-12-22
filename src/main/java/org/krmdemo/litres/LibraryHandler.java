package org.krmdemo.litres;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * AWS Lambda entry point (function URL, payload format 2.0):
 * {@code org.krmdemo.litres.LibraryHandler::handleRequest}.
 *
 * <p>Everything heavy is created once, in the static initializer: with SnapStart that work is part of the snapshot,
 * so a cold start does not repeat it. Environment: {@code TABLE}, {@code OWNER_KEY_SHA256}, {@code AWS_REGION}.
 */
public final class LibraryHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    private static final LibraryApi API = new LibraryApi(
        new Library(
            new DynamoBookStore(
                DynamoDbClient.builder()
                    .httpClient(UrlConnectionHttpClient.create())
                    .region(Region.of(System.getenv().getOrDefault("AWS_REGION", "us-east-1")))
                    .build(),
                System.getenv().getOrDefault("TABLE", "ai-litres-books")),
            Instant::now),
        new OwnerKey(System.getenv("OWNER_KEY_SHA256")));

    static {
        // One rendered page loads the template engine into the snapshot (this path never reads the table).
        API.handle(new LibraryApi.Request("GET", "/warm-up", Map.of(), Map.of(), null));
    }

    @Override
    public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
        LibraryApi.Request request = request(event);
        LibraryApi.Response r = API.handle(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("statusCode", r.status());
        Map<String, String> responseHeaders = new LinkedHashMap<>(r.headers());
        String cookie = responseHeaders.remove("set-cookie");
        out.put("headers", responseHeaders);
        if (cookie != null) {
            out.put("cookies", List.of(cookie));
        }
        out.put("body", "HEAD".equals(request.method()) ? "" : r.body());
        return out;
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
