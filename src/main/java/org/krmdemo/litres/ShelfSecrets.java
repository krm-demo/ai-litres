package org.krmdemo.litres;

import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;

/** The Google sign-in client and the key that signs the cookies of the shelf; both come from the SSM Parameter Store. */
record ShelfSecrets(String clientId, String clientSecret, String cookieKey) {

    private static final int SHORTEST_KEY = 32;

    /**
     * @param googleClient the JSON file that Google offers for download with a new client: {@code {"web": {"client_id",
     *                     "client_secret", ...}}}
     */
    static ShelfSecrets of(String googleClient, String cookieKey) {
        try {
            if (LibraryApi.JSON.readValue(googleClient, Map.class).get("web") instanceof Map<?, ?> web
                && web.get("client_id") instanceof String id && web.get("client_secret") instanceof String secret
                && cookieKey.strip().length() >= SHORTEST_KEY) {
                return new ShelfSecrets(id, secret, cookieKey.strip());
            }
        } catch (JsonProcessingException e) {
            // Without the cause: its message quotes the secret.
        }
        throw new IllegalStateException("the secrets of the shelf are not what scripts/bookshelf-secrets.sh writes");
    }

    /** Never in a log. */
    @Override
    public String toString() {
        return "ShelfSecrets[…]";
    }
}
