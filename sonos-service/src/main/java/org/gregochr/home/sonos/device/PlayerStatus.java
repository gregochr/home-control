package org.gregochr.home.sonos.device;

/**
 * What the service knows about whether it can reach a player. It is fed by every call to the player and never by a
 * NOTIFY.
 *
 * @param online whether our own last calls reached the player
 * @param apiDisabled whether the player answered 401 or 403, which means its UPnP API is off or needs a login
 * @param contacted whether any contact has succeeded or failed; until then the two above say nothing
 */
public record PlayerStatus(boolean online, boolean apiDisabled, boolean contacted) {

    /**
     * The status of a player that has been contacted.
     *
     * @param online whether our own last calls reached it
     * @param apiDisabled whether it refused the service
     */
    public PlayerStatus(boolean online, boolean apiDisabled) {
        this(online, apiDisabled, true);
    }

    /**
     * Whether commands to the player can work: it answers and does not refuse the service. The one rule behind a
     * room's reported {@code online}, the household's, the subscriptions and a command's check.
     *
     * @return true if so
     */
    public boolean usable() {
        return online && !apiDisabled;
    }
}
