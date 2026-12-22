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
 * <p>Programs send the key as {@code Authorization: Bearer <key>}. A browser gets it into a cookie on the sign-in
 * page: AWS renames the {@code WWW-Authenticate} header of a Lambda, so a browser would never ask for a password.
 */
public final class OwnerKey {

    /** The prefix {@code __Host-} makes browsers accept the cookie only over HTTPS, and only for this very host. */
    private static final String COOKIE = "__Host-ai-litres-key";
    private static final String COOKIE_RULES = "; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=";
    private static final int COOKIE_SECONDS = 90 * 24 * 60 * 60;

    private final byte[] sha256;

    /** @param sha256Hex SHA-256 of the key in hex; blank means that nobody is the owner (read-only for the public) */
    public OwnerKey(String sha256Hex) {
        String hex = sha256Hex == null ? "" : sha256Hex.strip().toLowerCase(Locale.ROOT);
        this.sha256 = hex.isEmpty() ? null : HexFormat.of().parseHex(hex);
        if (sha256 != null && sha256.length != 32) {
            throw new IllegalArgumentException("the owner key must be configured as a SHA-256 in hex");
        }
    }

    /**
     * Who sends these headers. A wrong key in {@code Authorization} is refused, not silently ignored; a cookie with
     * an old key only means that the browser is not signed in any more.
     */
    public Caller caller(Map<String, String> headers) {
        String authorization = authorization(headers);
        if (!authorization.isBlank()) {
            if (!isKey(bearer(authorization))) {
                throw new Refusal(401, "wrong key");
            }
            return Caller.OWNER;
        }
        for (String cookie : headers.getOrDefault("cookie", "").split(";")) {
            String[] pair = cookie.strip().split("=", 2);
            if (pair.length == 2 && pair[0].equals(COOKIE) && isKey(pair[1])) {
                return Caller.OWNER;
            }
        }
        return Caller.ANONYMOUS;
    }

    /** The cookie of a signed-in browser, made from an {@code Authorization} header with the right key. */
    String signIn(Map<String, String> headers) {
        String key = bearer(authorization(headers));
        if (!isKey(key)) {
            throw new Refusal(401, "wrong key");
        }
        return COOKIE + "=" + key + COOKIE_RULES + COOKIE_SECONDS;
    }

    static String signOut() {
        return COOKIE + "=" + COOKIE_RULES + 0;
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
