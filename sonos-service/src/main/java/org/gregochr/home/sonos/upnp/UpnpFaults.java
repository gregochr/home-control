package org.gregochr.home.sonos.upnp;

import org.gregochr.home.sonos.device.Refusal;

/** What a UPnP error code means (STEP-4, "Fault parsing"). */
public final class UpnpFaults {

    private UpnpFaults() {
    }

    /**
     * Maps an error code to its meaning.
     *
     * @param code the UPnP {@code errorCode}
     * @return the refusal; {@link Refusal#OTHER} for a code with no row in the table
     */
    public static Refusal refusal(int code) {
        return switch (code) {
            case 701, 711, 712, 715 -> Refusal.NOT_AVAILABLE_NOW;
            case 714, 716, 737, 738, 739, 804 -> Refusal.UNPLAYABLE;
            case 800 -> Refusal.NOT_COORDINATOR_OR_UNPLAYABLE;
            case 402 -> Refusal.INVALID_ARGS;
            default -> Refusal.OTHER;
        };
    }
}
