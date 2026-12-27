package org.krmdemo.litres;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.Parameter;

/**
 * AWS Lambda entry point of the closed shelf (function URL, payload format 2.0):
 * {@code org.krmdemo.litres.ShelfHandler::handleRequest}. A Lambda of its own with its own role: that of the public site
 * has no access to the book files.
 *
 * <p>With SnapStart the static initializer is a part of the snapshot, so it reads the books, but neither the secrets nor
 * the list of readers. Environment: infra/bookshelf.yaml.
 */
public final class ShelfHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    /** A changed secret is used after this time at the latest. */
    private static final Duration SECRETS = Duration.ofMinutes(5);

    private record Kept(ShelfSecrets secrets, Instant until) {
    }

    private static final Region REGION = Region.of(System.getenv().getOrDefault("AWS_REGION", "us-east-1"));
    private static final String BUCKET = env("FILES_BUCKET");
    private static final DynamoDbClient DB = DynamoDbClient.builder()
        .httpClient(UrlConnectionHttpClient.create()).region(REGION).build();
    private static final S3Client S3 = S3Client.builder()
        .httpClient(UrlConnectionHttpClient.create()).region(REGION).build();
    private static final SsmClient SSM = SsmClient.builder()
        .httpClient(UrlConnectionHttpClient.create()).region(REGION).build();

    private static final Shelf SHELF = new Shelf(new DynamoBookStore(DB, env("BOOKS_TABLE")),
        new ShelfStore(DB, env("FILES_TABLE"), env("SHELF_TABLE")), Instant::now);
    private static final ShelfSite SITE = new ShelfSite(SHELF,
        () -> ShelfConfig.parse(S3.getObjectAsBytes(o -> o.bucket(BUCKET).key(env("CONFIG_KEY"))).asUtf8String()),
        ShelfHandler::secrets, new GoogleSignIn(GoogleSignIn.TOKEN, env("SITE_URL") + "/callback", Instant::now),
        new ShelfLinks(S3Presigner.builder().region(REGION).build(), BUCKET), env("SITE_URL"), Instant::now);

    private static volatile Kept kept;

    static {
        try {
            SHELF.warmUp();
        } catch (RuntimeException e) {
            // Then the first request reads the books.
            System.err.println("WARN the books are not in the snapshot: " + e);
        }
        // One rendered page loads the template engine into the snapshot (without a cookie this is the sign-in page).
        SITE.handle(new LibraryApi.Request("GET", "/", Map.of(), Map.of(), null));
    }

    @Override
    public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
        LibraryApi.Request request = LambdaHttp.request(event);
        return LambdaHttp.answer(request, SITE.handle(request));
    }

    private static ShelfSecrets secrets() {
        Kept k = kept;
        Instant now = Instant.now();
        if (k == null || !now.isBefore(k.until())) {
            Map<String, String> values = SSM.getParameters(p -> p.names(env("GOOGLE_CLIENT"), env("COOKIE_KEY"))
                .withDecryption(true)).parameters().stream().collect(Collectors.toMap(Parameter::name, Parameter::value));
            Function<String, String> value = name -> values.getOrDefault(env(name), "");
            k = new Kept(ShelfSecrets.of(value.apply("GOOGLE_CLIENT"), value.apply("COOKIE_KEY")), now.plus(SECRETS));
            kept = k;
        }
        return k.secrets();
    }

    private static String env(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("the environment has no " + name);
        }
        return value;
    }
}
