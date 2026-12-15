package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * What the link is configured with (4c reads it from {@code sonos.*}).
 *
 * @param householdPin a hashed household id to follow, or blank to follow the only one found
 * @param advertiseIp the {@code advertise-ip}, if set
 * @param route finds the local address a speaker can reach (a UDP connect in production)
 * @param eventBind where the NOTIFY listener binds ({@code 0.0.0.0:<event-port>} in production)
 * @param seeds speaker addresses to ask when SSDP finds nothing (the speaker port is already in each)
 * @param timings every duration and bound
 * @param connectTimeout how long a connect to a speaker may take (2 s in production)
 * @param mdnsChannels opens the channel of each mDNS search round on the interface of the link's local address,
 *     or empty when mDNS is off ({@code sonos.mdns}, on by default)
 */
public record LinkSettings(String householdPin, Optional<InetAddress> advertiseIp, LocalAddress.Route route,
                           InetSocketAddress eventBind, List<InetSocketAddress> seeds, LinkTimings timings,
                           Duration connectTimeout, Optional<MdnsChannelSource> mdnsChannels) {

    /**
     * Copies the seeds.
     *
     * @throws NullPointerException if a part is null
     */
    public LinkSettings {
        seeds = List.copyOf(seeds);
    }
}
