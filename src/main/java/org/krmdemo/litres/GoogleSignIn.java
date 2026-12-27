package org.krmdemo.litres;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * Sign-in with Google (https://developers.google.com/identity/openid-connect/openid-connect, the server flow). It asks
 * for the email address only and keeps nothing: no token leaves this class.
 */
final class GoogleSignIn {

    static final URI AUTHORIZE = URI.create("https://accounts.google.com/o/oauth2/v2/auth");
    static final URI TOKEN = URI.create("https://oauth2.googleapis.com/token");
    private static final Duration TIMEOUT = Duration.ofSeconds(8);

    private final URI token;
    private final String callback;
    private final Supplier<Instant> clock;

    /**
     * @param token    {@link #TOKEN}, or a pretended one in the tests
     * @param callback where Google sends the browser back, exactly as it stands in the settings of the client
     */
    GoogleSignIn(URI token, String callback, Supplier<Instant> clock) {
        this.token = token;
        this.callback = callback;
        this.clock = clock;
    }

    /** The page of Google that asks who the visitor is; {@code once} is a random text that belongs to this sign-in. */
    String page(ShelfSecrets secrets, String once) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("client_id", secrets.clientId());
        q.put("redirect_uri", callback);
        q.put("response_type", "code");
        q.put("scope", "openid email");
        q.put("state", once);
        q.put("nonce", once);
        // A shared computer may be signed in to the account of somebody else.
        q.put("prompt", "select_account");
        return AUTHORIZE + "?" + form(q);
    }

    /** The account of the visitor with its verified address, for the code that Google gave to the browser. */
    ShelfSession.Account account(ShelfSecrets secrets, String code, String once) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("code", code);
        q.put("client_id", secrets.clientId());
        q.put("client_secret", secrets.clientSecret());
        q.put("redirect_uri", callback);
        q.put("grant_type", "authorization_code");
        Map<?, ?> claims = claims(post(form(q)));
        // The signature is not checked: the token came straight from Google over HTTPS, not through the browser.
        boolean ours = secrets.clientId().equals(claims.get("aud")) && once.equals(claims.get("nonce"))
            && ("https://accounts.google.com".equals(claims.get("iss")) || "accounts.google.com".equals(claims.get("iss")))
            && claims.get("exp") instanceof Number end && end.longValue() > clock.get().getEpochSecond();
        if (!ours) {
            throw new IllegalStateException("the token of Google is not for this sign-in");
        }
        if (!(claims.get("email") instanceof String email) || !Boolean.TRUE.equals(claims.get("email_verified"))) {
            throw new Refusal(403, "Google не подтвердил адрес почты этого аккаунта.");
        }
        if (!(claims.get("sub") instanceof String id) || !id.matches("[!-~]{1,255}")) {
            throw new IllegalStateException("the token of Google has no id of the account");
        }
        return new ShelfSession.Account(email, id);
    }

    private String post(String body) {
        HttpRequest request = HttpRequest.newBuilder(token).timeout(TIMEOUT)
            .header("content-type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()) {
            HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 400) {
                // An old or used code, for example after the page was loaded again.
                throw new Refusal(400, ShelfSite.TRY_AGAIN);
            }
            if (r.statusCode() != 200) {
                throw new IllegalStateException("Google answered " + r.statusCode() + " instead of a token");
            }
            return r.body();
        } catch (IOException e) {
            throw new IllegalStateException("Google did not answer: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        }
    }

    /** What the ID token says. */
    private static Map<?, ?> claims(String answer) {
        try {
            if (LibraryApi.JSON.readValue(answer, Map.class).get("id_token") instanceof String jwt
                && jwt.split("\\.").length == 3) {
                return LibraryApi.JSON.readValue(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), Map.class);
            }
        } catch (JsonProcessingException e) {
            // Without the cause: its message quotes the token.
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("Google sent no ID token");
    }

    private static String form(Map<String, String> fields) {
        return fields.entrySet().stream()
            .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
            .collect(Collectors.joining("&"));
    }
}
