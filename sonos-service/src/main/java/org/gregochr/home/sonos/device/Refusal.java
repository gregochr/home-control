package org.gregochr.home.sonos.device;

/** The meaning of a UPnP fault, so the command layer never sees a UPnP code. */
public enum Refusal {

    /** Not possible right now (701, 711, 712, 715). */
    NOT_AVAILABLE_NOW,

    /**
     * The content cannot be played (714, 716, 737 to 739, 804). 804 is what a speaker answered to an add of an Apple
     * Music playlist or album it does not know.
     */
    UNPLAYABLE,

    /** Not the coordinator, or the content cannot be played (800); the command layer decides which. */
    NOT_COORDINATOR_OR_UNPLAYABLE,

    /** Invalid arguments (402). */
    INVALID_ARGS,

    /** Any other fault; the call's code says which. */
    OTHER
}
