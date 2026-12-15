package org.gregochr.home.platform.core.state;

/**
 * Why a long-running command (a ramp, ADR-0033) was cancelled, as {@code cancelReason} carries it in an outcome and in
 * a {@code command} event. It is {@code cancelReason} and not {@code reason}, because a problem's {@code reason}
 * extension already means something else in the same JSON.
 */
public enum CancelReason {
    /** A newer command of the same kind on the same resource took its place. */
    REPLACED("replaced"),
    /** The client deleted it. */
    DELETED("deleted"),
    /** A later command of the same family on the resource, or on an overlapping one, overrode it. */
    OVERRIDDEN("overridden"),
    /** An all-off swept it away. */
    ALL_OFF("all-off"),
    /** The device was changed from outside the service. */
    EXTERNAL_CHANGE("external-change"),
    /** The room's playback was paused. */
    PAUSED("paused"),
    /** The device stayed offline until the command's end passed. */
    DEVICE_OFFLINE("device-offline"),
    /** The resource has left. */
    RESOURCE_GONE("resource-gone");

    private final String wire;

    CancelReason(String wire) {
        this.wire = wire;
    }

    /**
     * Returns the name used on the wire.
     *
     * @return for example {@code external-change}
     */
    public String wire() {
        return wire;
    }
}
