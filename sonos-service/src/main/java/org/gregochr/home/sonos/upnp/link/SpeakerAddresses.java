package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.gregochr.home.sonos.upnp.AddressCheck;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/**
 * The pure address check for a speaker, which every address a message names goes through (PLAN 5.2): an SSDP reply,
 * a seed, and each {@code Location} in a zone group state. It adds the service's own advertise address to the
 * ranges {@link AddressCheck} refuses, so a speaker list can never send the service to itself. The own address is
 * set once the link has chosen it, which is after the first policy is built, so the check reads it when it runs.
 */
public final class SpeakerAddresses {

    private final AtomicReference<InetAddress> own = new AtomicReference<>();

    /**
     * Records the service's own advertise address.
     *
     * @param address the address, or empty when eventing is off and there is none
     */
    public void own(Optional<InetAddress> address) {
        own.set(address.orElse(null));
    }

    /**
     * The service's own advertise address, as last recorded.
     *
     * @return the address, or empty until the link has chosen one or when eventing is off
     */
    public Optional<InetAddress> ownAddress() {
        return Optional.ofNullable(own.get());
    }

    /**
     * Tells whether an address could be a speaker's.
     *
     * @param address the address
     * @return true if {@link AddressCheck} accepts it and it is not this service's own address
     */
    public boolean isAcceptable(InetAddress address) {
        return AddressCheck.isAcceptable(address) && !address.equals(own.get());
    }

    /**
     * The production policy: an acceptable address on the speaker port.
     *
     * @return a policy that reads the own address each time it is asked
     */
    public SpeakerEndpointPolicy policy() {
        return address -> address.getPort() == SpeakerEndpointPolicy.SPEAKER_PORT
            && isAcceptable(address.getAddress());
    }
}
