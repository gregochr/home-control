package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import org.gregochr.home.sonos.device.PlayerId;

/**
 * Whether an mDNS claim is checked against the player its address says it is (ADR-0031). The absence of a check is a
 * value of its own, {@link #NONE}, so that no caller has to read a null as a flag.
 */
sealed interface PlayerCheck {

    /** Makes no player check: an mDNS claim is confirmed by its household alone. */
    PlayerCheck NONE = new None();

    /**
     * A check that asks each claim's address which player it is.
     *
     * @param playerOf answers an address with the player it is, or nothing when it cannot say
     * @return the check
     * @throws NullPointerException if {@code playerOf} is null
     */
    static PlayerCheck asking(Function<InetSocketAddress, Optional<PlayerId>> playerOf) {
        return new Asks(Objects.requireNonNull(playerOf, "playerOf"));
    }

    /** No check. */
    record None() implements PlayerCheck {
    }

    /**
     * A check by asking.
     *
     * @param playerOf answers an address with the player it is, or nothing when it cannot say
     */
    record Asks(Function<InetSocketAddress, Optional<PlayerId>> playerOf) implements PlayerCheck {
    }
}
