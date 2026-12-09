package org.gregochr.home.deck.events;

/** Lets tests outside the events package set a mirror's failure candidate, as an applied command event would. */
public final class MirrorFailureKit {

    private MirrorFailureKit() {
    }

    /** Makes the outcome the mirror's latest failure. */
    public static void failure(Mirror mirror, CommandOutcome outcome) {
        mirror.locked(() -> {
            mirror.failure(outcome);
            return null;
        });
    }
}
