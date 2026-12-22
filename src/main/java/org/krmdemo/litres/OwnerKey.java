package org.krmdemo.litres;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Tells the owner from everybody else by a long random key. Only the SHA-256 of the key is configured, so neither
 * the Lambda settings nor the CloudFormation stack contain the key itself.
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

    /**
     * Reads the {@code Authorization} header: {@code Bearer <key>} (programs) or {@code Basic} with the key as the
     * password (browsers). No header means an anonymous caller; a wrong key is refused, not silently ignored.
     */
    public Caller caller(String authorization) {
        if (authorization == null || authorization.isBlank()) {
            return Caller.ANONYMOUS;
        }
        String key = key(authorization.strip());
        if (key == null || sha256 == null || !MessageDigest.isEqual(sha256, hash(key))) {
            throw new Refusal(401, "wrong key");
        }
        return Caller.OWNER;
    }

    private static String key(String header) {
        int space = header.indexOf(' ');
        String scheme = space < 0 ? "" : header.substring(0, space).toLowerCase(Locale.ROOT);
        String rest = header.substring(space + 1).strip();
        if (scheme.equals("bearer")) {
            return rest;
        }
        if (scheme.equals("basic")) {
            try {
                String pair = new String(Base64.getDecoder().decode(rest), StandardCharsets.UTF_8);
                return pair.substring(pair.indexOf(':') + 1);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return null;
    }

    static byte[] hash(String key) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
