package org.gregochr.home.sonos.config;

import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

import org.gregochr.home.sonos.relay.Upstream;

/**
 * The network the radio relay runs on. There is none in tests that do not ask for one, and then the relay is off.
 *
 * @param bind where the relay listens, given its port
 * @param certificateFetchesAreOff whether no JDK setting lets a station's certificate cause a fetch
 * @param upstream opens the connections to stations; call it only if fetches are off
 */
record RelayNetwork(IntFunction<InetSocketAddress> bind, BooleanSupplier certificateFetchesAreOff,
                    Opener upstream) {

    /** Makes the upstream, which may be {@link AutoCloseable}. */
    @FunctionalInterface
    interface Opener {

        Upstream open() throws GeneralSecurityException;
    }
}
