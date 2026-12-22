package org.krmdemo.litres;

/** A request the library refuses, with the HTTP status that says why and a message for the caller. */
public final class Refusal extends RuntimeException {

    private final int status;

    public Refusal(int status, String message) {
        super(message, null, false, false);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
