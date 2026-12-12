package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The production {@link AdvertisedSubnet}: the prefix is read from the host's interfaces for the advertise address
 * and kept for that address, and read again if the link advertises another one. A prefix shorter than /16 is used all
 * the same, with one WARN a time it is read, because it makes the subnet check nearly vacuous (ADR-0030).
 */
final class InterfaceSubnet implements AdvertisedSubnet {

    private static final Logger LOG = LoggerFactory.getLogger(InterfaceSubnet.class);
    private static final int WARN_BELOW = 16;

    /** A prefix read for an advertise address. */
    private record Known(InetAddress address, Prefix prefix) {
    }

    private final Supplier<Optional<InetAddress>> advertise;
    private final Function<InetAddress, Optional<Prefix>> reader;
    private volatile Known known;

    InterfaceSubnet(Supplier<Optional<InetAddress>> advertise, Function<InetAddress, Optional<Prefix>> reader) {
        this.advertise = advertise;
        this.reader = reader;
    }

    @Override
    public Optional<Prefix> prefix() {
        Optional<InetAddress> address = advertise.get();
        if (address.isEmpty()) {
            return Optional.empty();
        }
        Known read = known;
        if (read != null && read.address().equals(address.get())) {
            return Optional.of(read.prefix());
        }
        Optional<Prefix> found = reader.apply(address.get());
        found.ifPresent(prefix -> remember(address.get(), prefix));
        return found;
    }

    private void remember(InetAddress address, Prefix prefix) {
        known = new Known(address, prefix);
        if (prefix.length() < WARN_BELOW) {
            LOG.warn("The advertised network has a prefix of /{}, so the art subnet check is almost vacuous",
                prefix.length());
        }
    }
}
