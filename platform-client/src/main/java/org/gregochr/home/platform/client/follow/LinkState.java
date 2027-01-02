package org.gregochr.home.platform.client.follow;

/** What a client's own stream to one service looks like (STEP-5, "Heartbeat, idle timeout and freshness"). */
public enum LinkState {

    /** No connection. */
    OFFLINE("offline"),

    /** Connected, but not yet caught up. */
    SYNCING("syncing"),

    /** Connected, caught up and heard from within the freshness window. */
    OK("ok"),

    /** Connected and caught up, but silent for longer than the freshness window. */
    STALE("stale");

    private final String wire;

    LinkState(String wire) {
        this.wire = wire;
    }

    /**
     * Returns the state's name as a client shows it.
     *
     * @return {@code offline}, {@code syncing}, {@code ok} or {@code stale}
     */
    public String wire() {
        return wire;
    }
}
