package org.gregochr.home.platform.client.follow;

/** Lets tests outside the follow package open a stream's freshness, as a connected and caught-up stream would. */
public final class FreshnessKit {

    private FreshnessKit() {
    }

    /** Marks the stream connected and caught up, heard just now. */
    public static void connectedAndCaughtUp(Freshness freshness) {
        freshness.opened();
        freshness.caughtUp();
    }
}
