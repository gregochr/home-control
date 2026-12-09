package org.gregochr.home.deck.companion;

/** Whether Companion is answering: not known until the first answer, then up or down by the latest outcome. */
enum Reach {

    /** Nothing has been sent, or nothing has ended with an answer or a failure yet. */
    UNKNOWN("unknown"),

    /** The latest request ended with an answer, whatever its status. */
    UP("yes"),

    /** The latest request ended with no proper answer. */
    DOWN("no");

    private final String wire;

    Reach(String wire) {
        this.wire = wire;
    }

    /** The word the health component shows: {@code unknown}, {@code yes} or {@code no}. */
    String wire() {
        return wire;
    }
}
