package org.krmdemo.litres;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Function;

import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Links to the files of the closed bucket. A link works for one minute, long enough to start the download. */
final class ShelfLinks implements Function<Shelf.BookFile, String> {

    static final Duration LASTS = Duration.ofMinutes(1);

    /** Where the links lead, for the Content-Security-Policy of the page that opens them. */
    static final String HOSTS = "https://*.s3.us-east-1.amazonaws.com https://*.s3.amazonaws.com";

    private final S3Presigner presigner;
    private final String bucket;

    ShelfLinks(S3Presigner presigner, String bucket) {
        this.presigner = presigner;
        this.bucket = bucket;
    }

    @Override
    public String apply(Shelf.BookFile file) {
        // The plain name is for old browsers, the second one for names with other letters.
        String name = "attachment; filename=\"" + file.name().replaceAll("[^ -~]", "_") + "\"; filename*=UTF-8''"
            + URLEncoder.encode(file.name(), StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A");
        return presigner.presignGetObject(p -> p.signatureDuration(LASTS).getObjectRequest(o -> o.bucket(bucket)
            .key(file.s3Key()).responseContentDisposition(name).responseContentType("application/x-mobipocket-ebook")))
            .url().toString();
    }
}
