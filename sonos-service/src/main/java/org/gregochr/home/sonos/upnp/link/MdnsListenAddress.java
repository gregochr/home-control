package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Optional;

/**
 * Opens the channel of each mDNS search round on the local address to listen on (ADR-0031). That is the address the
 * link accepted for its events ({@link SpeakerAddresses#ownAddress()}) when there is one. When there is none, because
 * the service started before the network was up or the event listener could not bind, the address is chosen afresh
 * for this round from the same inputs eventing uses, so discovery does not depend on eventing having started. A fresh
 * choice is never recorded: the address belongs to eventing.
 */
final class MdnsListenAddress implements MdnsChannelFactory {

    private final MdnsChannelSource source;
    private final SpeakerAddresses addresses;
    private final LinkSettings settings;

    /**
     * Builds the factory.
     *
     * @param source opens a channel on the interface of an address
     * @param addresses holds the address the link accepted, if it did
     * @param settings supplies the {@code advertise-ip}, the first seed and the route for a fresh choice
     */
    MdnsListenAddress(MdnsChannelSource source, SpeakerAddresses addresses, LinkSettings settings) {
        this.source = source;
        this.addresses = addresses;
        this.settings = settings;
    }

    @Override
    public MdnsChannel open() throws IOException {
        Optional<InetAddress> accepted = addresses.ownAddress();
        if (accepted.isPresent()) {
            return source.open(accepted.get());
        }
        LocalAddress.Choice choice = LocalAddress.choose(settings.advertiseIp(),
            settings.seeds().stream().findFirst().map(InetSocketAddress::getAddress), settings.route());
        if (!choice.accepted()) {
            throw new IOException("There is no local address to listen on: " + choice.reason());
        }
        return source.open(choice.address());
    }
}
