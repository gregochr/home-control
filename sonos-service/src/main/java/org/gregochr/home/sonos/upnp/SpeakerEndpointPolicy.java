package org.gregochr.home.sonos.upnp;

import java.net.InetSocketAddress;

/**
 * Says which addresses a topology may name as a speaker. It is injected, never read from configuration, so no
 * property can widen it: production accepts only an address {@link AddressCheck} accepts, on port 1400; a test
 * passes a policy that lists its fake speakers' ports on the loopback address.
 */
@FunctionalInterface
public interface SpeakerEndpointPolicy {

    /** The port every Sonos speaker serves its UPnP API on. */
    int SPEAKER_PORT = 1400;

    /**
     * Tells whether an address is acceptable as a speaker.
     *
     * @param address the host and port from a {@code Location}
     * @return true to accept it
     */
    boolean accepts(InetSocketAddress address);

    /**
     * The production policy.
     *
     * @return a policy that accepts an address {@link AddressCheck} accepts, on {@link #SPEAKER_PORT}
     */
    static SpeakerEndpointPolicy production() {
        return address -> address.getPort() == SPEAKER_PORT && AddressCheck.isAcceptable(address.getAddress());
    }
}
