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
 * The cookie of somebody who signed in with Google: their account, the end of the session and a signature. It only says
 * who they are; whether they may come in, and whether they may look on behalf of a reader, is asked of {@link ShelfConfig} on
 * every request.
 */
final class ShelfSession {

    /** An account of Google: the address, and the id that stays the same when the address changes. */
    record Account(String email, String googleId) {
    }

    /** @param as the mailbox of the reader on whose behalf the owner looks at the shelf, or {@code null} */
    record Session(Account account, String as, Instant until) {
    }

    static final Duration LASTS = Duration.ofDays(90);
    /** The prefix {@code __Host-} makes browsers accept a cookie only over HTTPS, and only for this very host. */
    static final String COOKIE = "__Host-shelf-session";
    private static final Pattern VALUE = Pattern.compile("([A-Za-z0-9_-]+)\\.([0-9]{1,12})\\.([0-9a-f]{64})");

    private ShelfSession() {
    }

    static String signIn(Account account, String key, Instant now) {
        return cookie(new Session(account, null, now.plus(LASTS)), key, now);
    }

    /** The same session, which ends when it did before, on behalf of this reader; {@code null} for nobody. */
    static String as(Session session, String mailbox, String key, Instant now) {
        return cookie(new Session(session.account(), mailbox, session.until()), key, now);
    }

    /** Stands for a reader in an address, so that no log gets the mailbox. */
    static String id(String mailbox, String key) {
        return signature(key, "as " + mailbox).substring(0, 16);
    }

    private static String cookie(Session s, String key, Instant now) {
        String who = Base64.getUrlEncoder().withoutPadding().encodeToString((s.account().googleId() + " " + s.account().email()
            + (s.as() == null ? "" : " " + s.as())).getBytes(StandardCharsets.UTF_8)) + "." + s.until().getEpochSecond();
        return cookie(COOKIE, who + "." + signature(key, who), Duration.between(now, s.until()));
    }

    static String signOut() {
        return cookie(COOKIE, "", Duration.ZERO);
    }

    /** The session in the cookie; empty without a cookie, after its end, or with a wrong signature. */
    static Optional<Session> session(Map<String, String> headers, String key, Instant now) {
        Matcher m = VALUE.matcher(read(headers, COOKIE));
        if (!m.matches()) {
            return Optional.empty();
        }
        byte[] expected = signature(key, m.group(1) + "." + m.group(2)).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, m.group(3).getBytes(StandardCharsets.US_ASCII))
            || now.getEpochSecond() >= Long.parseLong(m.group(2))) {
            return Optional.empty();
        }
        String[] who = new String(Base64.getUrlDecoder().decode(m.group(1)), StandardCharsets.UTF_8).split(" ", 3);
        // The cookies of the first day had only the address: those people sign in once more.
        return who.length < 2 ? Optional.empty() : Optional.of(new Session(new Account(who[1], who[0]), who.length == 3 ? who[2] : null,
            Instant.ofEpochSecond(Long.parseLong(m.group(2)))));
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
