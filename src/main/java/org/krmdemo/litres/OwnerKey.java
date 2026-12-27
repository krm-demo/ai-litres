package org.krmdemo.litres;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/**
 * Tells the owner from everybody else by a long random key. Only the SHA-256 of the key is configured, so neither
 * the Lambda settings nor the CloudFormation stack contain the key itself.
 *
 * <p>Programs send the key as {@code Authorization: Bearer <key>}, and so does the page {@code /docs} when the owner types
 * it there. No page signs a browser in.
 */
public final class OwnerKey {

    private final byte[] sha256;

    /** @param sha256Hex SHA-256 of the key in hex; blank means that nobody is the owner (read-only for the public) */
    public OwnerKey(String sha256Hex) {
        String hex = sha256Hex == null ? "" : sha256Hex.strip().toLowerCase(Locale.ROOT);
        this.sha256 = hex.isEmpty() ? null : HexFormat.of().parseHex(hex);
        if (sha256 != null && sha256.length != 32) {
            throw new IllegalArgumentException("the owner key must be configured as a SHA-256 in hex");
        }
    }

    /** Who sends these headers. A wrong key in {@code Authorization} is refused, not silently ignored. */
    public Caller caller(Map<String, String> headers) {
        String authorization = authorization(headers);
        if (authorization.isBlank()) {
            return Caller.ANONYMOUS;
        }
        if (!isKey(bearer(authorization))) {
            throw new Refusal(401, "wrong key");
        }
        return Caller.OWNER;
    }

    /**
     * The {@code Authorization} header of the visitor. Behind CloudFront that header holds the signature of CloudFront
     * for AWS, and the visitor's one comes as {@code x-viewer-authorization} (see infra/library-api.yaml).
     */
    private static String authorization(Map<String, String> headers) {
        String own = headers.getOrDefault("authorization", "");
        return headers.getOrDefault("x-viewer-authorization", own.startsWith("AWS4-") ? "" : own);
    }

    private boolean isKey(String key) {
        return key != null && sha256 != null && MessageDigest.isEqual(sha256, hash(key));
    }

    private static String bearer(String authorization) {
        String header = authorization.strip();
        return header.regionMatches(true, 0, "Bearer ", 0, 7) ? header.substring(7).strip() : null;
    }

    static byte[] hash(String key) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
