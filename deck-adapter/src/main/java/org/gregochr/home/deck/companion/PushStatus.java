package org.gregochr.home.deck.companion;

/** Where one variable's push stands, as {@code GET /v1/variables} reports it. */
public enum PushStatus {

    /** Companion holds the latest value. */
    OK("ok"),

    /** A newer value is waiting to be sent, or its request is in flight. */
    PENDING("pending"),

    /** Companion answered 404: the variable does not exist there; it is retried at the next resync. */
    MISSING("missing"),

    /** Companion refused the variable with a 4xx; it is retried at the next resync. */
    PARKED("parked"),

    /** No value has been offered yet: the service it depends on has not reported. */
    UNPUSHED("unpushed");

    private final String wire;

    PushStatus(String wire) {
        this.wire = wire;
    }

    /**
     * Returns the word shown in the variable list.
     *
     * @return {@code ok}, {@code pending}, {@code missing}, {@code parked} or {@code unpushed}
     */
    public String wire() {
        return wire;
    }
}
