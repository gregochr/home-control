package org.gregochr.home.history.store;

/**
 * Why a gap happened. The store knows of a pause for want of writing and of an event passed over; the rest follows the
 * position.
 */
enum GapReason {
    FIRST("first"),
    SERVICE_RESTARTED("service-restarted"),
    TOO_FAR_BEHIND("too-far-behind"),
    UNREADABLE_EVENT("unreadable-event"),
    FAULT("fault"),
    DISK("disk"),
    CANNOT_WRITE("cannot-write"),
    CLOCK_MOVED_BACK("clock-moved-back"),
    UNKNOWN("");

    private final String wire;

    GapReason(String wire) {
        this.wire = wire;
    }

    String wire() {
        return wire;
    }

    /** This reason if it is a known cause, else what the saved position says. */
    GapReason of(Followed position, String epoch) {
        if (position == null) {
            return FIRST;
        }
        if (this != UNKNOWN) {
            return this;
        }
        return position.epoch().equals(epoch) ? TOO_FAR_BEHIND : SERVICE_RESTARTED;
    }
}
