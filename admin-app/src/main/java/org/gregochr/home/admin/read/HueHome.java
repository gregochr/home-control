package org.gregochr.home.admin.read;

/**
 * The Hue service's status resource, {@code bridge/home}.
 *
 * @param online whether commands can work, or null when the state did not say
 * @param pendingCommandId the newest queued or running command, or null
 */
public record HueHome(Boolean online, String pendingCommandId) {

    /** What a page has when the state held no status resource. */
    public static final HueHome UNKNOWN = new HueHome(null, null);
}
