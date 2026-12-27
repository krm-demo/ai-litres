package org.krmdemo.litres;

import java.time.Instant;
import java.util.Map;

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
        LibraryApi.Request request = LambdaHttp.request(event);
        return LambdaHttp.answer(request, isOpenDoor(context) && !LibraryApi.isMcp(request.path())
            ? LibraryApi.json(404, Map.of("error", "only " + McpServer.PATH + " is here")) : API.handle(request));
    }

    /**
     * Whether the request came through the alias "mcp", whose address needs no signature (infra/library-api.yaml). Everything but
     * the MCP server stays behind the other address, which opens only to our CloudFront.
     */
    private static boolean isOpenDoor(Context context) {
        return context != null && context.getInvokedFunctionArn() != null && context.getInvokedFunctionArn().endsWith(":mcp");
    }
}
