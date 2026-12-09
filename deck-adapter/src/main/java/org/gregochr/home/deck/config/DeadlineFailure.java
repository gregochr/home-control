package org.gregochr.home.deck.config;

import java.io.IOException;

/**
 * An exchange with Companion that ended without an answer: the body was over the cap, or the connection failed. It
 * names the kind of failure in one word and never the URL, so whatever logs it is safe. {@code RestClient} wraps it
 * in a {@code ResourceAccessException}.
 */
final class DeadlineFailure extends IOException {

    private static final long serialVersionUID = 1L;

    private final String kind;

    DeadlineFailure(String kind) {
        super("the exchange with Companion failed: " + kind);
        this.kind = kind;
    }

    /** One lowercase word, hyphenated, for what went wrong: {@code connect-refused}, {@code reset}, ... */
    String kind() {
        return kind;
    }
}
