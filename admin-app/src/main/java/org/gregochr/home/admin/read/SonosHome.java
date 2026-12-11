package org.gregochr.home.admin.read;

/**
 * The Sonos service's status resource, {@code household/home}.
 *
 * @param online whether any player is usable, or null when the state did not say
 * @param pendingCommandId the newest queued or running command, or null
 */
public record SonosHome(Boolean online, String pendingCommandId) {

    /** What a page has when the state held no status resource. */
    public static final SonosHome UNKNOWN = new SonosHome(null, null);
}
