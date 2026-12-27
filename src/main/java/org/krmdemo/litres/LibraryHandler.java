package org.krmdemo.litres;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * AWS Lambda entry point (function URL, payload format 2.0):
 * {@code org.krmdemo.litres.LibraryHandler::handleRequest}.
 *
 * <p>Everything heavy is created once, in the static initializer: with SnapStart that work is part of the snapshot,
 * so a cold start does not repeat it. Environment: {@code TABLE}, {@code REVIEWS_TABLE}, {@code AUTHORS_TABLE},
 * {@code OWNER_KEY_SHA256}, {@code AWS_REGION}.
 */
public final class LibraryHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    /** A shorter answer fits into one or two network packets anyway. */
    private static final int WORTH_PACKING = 2000;

    private static final Region REGION = Region.of(System.getenv().getOrDefault("AWS_REGION", "us-east-1"));

    private static final DynamoDbClient DB = DynamoDbClient.builder()
        .httpClient(UrlConnectionHttpClient.create()).region(REGION).build();
    private static final Library LIBRARY = new Library(
        new DynamoBookStore(DB, System.getenv().getOrDefault("TABLE", "ai-litres-books")),
        new ReviewStore(DB, System.getenv().getOrDefault("REVIEWS_TABLE", "ai-litres-reviews")),
        new AuthorStore(DB, System.getenv().getOrDefault("AUTHORS_TABLE", "ai-litres-authors")), Instant::now);
    private static final LibraryApi API = new LibraryApi(LIBRARY, new OwnerKey(System.getenv("OWNER_KEY_SHA256")),
        new CloudWatchCalls(
            CloudWatchClient.builder().httpClient(UrlConnectionHttpClient.create()).region(REGION).build(),
            System.getenv().getOrDefault("AWS_LAMBDA_FUNCTION_NAME", "ai-litres-api"), Instant::now));

    static {
        if (System.getenv("TABLE") != null) {
            try {
                // The books and their index become part of the snapshot; later only a changed version is read again.
                LIBRARY.warmUp();
            } catch (RuntimeException e) {
                // A first deployment may be faster than its table; then the first request reads it.
                System.err.println("WARN the books are not in the snapshot: " + e);
            }
        }
        // One rendered page loads the template engine into the snapshot (this path is a 404).
        API.handle(new LibraryApi.Request("GET", "/warm-up", Map.of(), Map.of(), null));
    }

    @Override
    public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
        LibraryApi.Request request = request(event);
        LibraryApi.Response r = isOpenDoor(context) && !LibraryApi.isMcp(request.path())
            ? LibraryApi.json(404, Map.of("error", "only " + McpServer.PATH + " is here")) : API.handle(request);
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

    /**
     * Whether the request came through the alias "mcp", whose address needs no signature (infra/library-api.yaml). Everything but
     * the MCP server stays behind the other address, which opens only to our CloudFront.
     */
    private static boolean isOpenDoor(Context context) {
        return context != null && context.getInvokedFunctionArn() != null && context.getInvokedFunctionArn().endsWith(":mcp");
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
