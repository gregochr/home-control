package org.gregochr.home.sonos.device;

import org.gregochr.home.platform.core.state.Known;

/**
 * Whether a player answers, and whether it refuses the service, each said or not yet known.
 *
 * @param reachable whether it can be used at all: said once any contact has succeeded or failed
 * @param refuses whether it answered 401 or 403: said only once its API has answered
 */
public record PlayerStatus(Known<Boolean> reachable, Known<Boolean> refuses) {

    /** A player of which nothing is known. */
    public static final PlayerStatus UNCONTACTED = new PlayerStatus(Known.unknown(), Known.unknown());

    /**
     * A status of which both are known.
     *
     * @param online whether it answers
     * @param apiDisabled whether it refuses the service
     */
    public PlayerStatus(boolean online, boolean apiDisabled) {
        this(Known.of(online), Known.of(apiDisabled));
    }

    /**
     * Whether the player answers.
     *
     * @return true only if it is known to
     */
    public boolean online() {
        return reachable.orElse(false);
    }

    /**
     * Whether the player refuses the service.
     *
     * @return true only if it is known to
     */
    public boolean apiDisabled() {
        return refuses.orElse(false);
    }

    /**
     * Whether commands to the player can work: it answers and does not refuse the service.
     *
     * @return true if usable
     */
    public boolean usable() {
        return online() && !apiDisabled();
    }

    /**
     * Whether it is known that commands can or cannot work.
     *
     * @return said once it is
     */
    public Known<Boolean> saidUsable() {
        if (Boolean.FALSE.equals(reachable.value()) || Boolean.TRUE.equals(refuses.value())) {
            return Known.of(false);
        }
        // neither says no, so once both are said it is usable
        return Known.of(usable()).onlyIf(reachable.said() && refuses.said());
    }
}
