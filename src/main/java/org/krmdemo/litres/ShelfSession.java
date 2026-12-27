package org.krmdemo.litres;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The cookie of somebody who signed in with Google: their address, the end of the session and a signature. It only says
 * who they are; whether they may come in is asked of {@link ShelfConfig} on every request.
 */
final class ShelfSession {

    static final Duration LASTS = Duration.ofDays(90);
    /** The prefix {@code __Host-} makes browsers accept a cookie only over HTTPS, and only for this very host. */
    static final String COOKIE = "__Host-shelf-session";
    private static final Pattern VALUE = Pattern.compile("([A-Za-z0-9_-]+)\\.([0-9]{1,12})\\.([0-9a-f]{64})");

    private ShelfSession() {
    }

    static String signIn(String email, String key, Instant now) {
        String who = Base64.getUrlEncoder().withoutPadding().encodeToString(email.getBytes(StandardCharsets.UTF_8))
            + "." + now.plus(LASTS).getEpochSecond();
        return cookie(COOKIE, who + "." + signature(key, who), LASTS);
    }

    static String signOut() {
        return cookie(COOKIE, "", Duration.ZERO);
    }

    /** The address in the cookie; empty without a cookie, after its end, or with a wrong signature. */
    static Optional<String> email(Map<String, String> headers, String key, Instant now) {
        Matcher m = VALUE.matcher(read(headers, COOKIE));
        if (!m.matches()) {
            return Optional.empty();
        }
        byte[] expected = signature(key, m.group(1) + "." + m.group(2)).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, m.group(3).getBytes(StandardCharsets.US_ASCII))
            || now.getEpochSecond() >= Long.parseLong(m.group(2))) {
            return Optional.empty();
        }
        return Optional.of(new String(Base64.getUrlDecoder().decode(m.group(1)), StandardCharsets.UTF_8));
    }

    static String cookie(String name, String value, Duration lasts) {
        return name + "=" + value + "; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=" + lasts.toSeconds();
    }

    /** The value of a cookie, or an empty text. */
    static String read(Map<String, String> headers, String name) {
        for (String cookie : headers.getOrDefault("cookie", "").split(";")) {
            String[] pair = cookie.strip().split("=", 2);
            if (pair.length == 2 && pair[0].equals(name)) {
                return pair[1];
            }
        }
        return "";
    }

    private static String signature(String key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
