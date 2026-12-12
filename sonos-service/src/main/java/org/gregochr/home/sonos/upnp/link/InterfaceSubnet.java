package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.util.Optional;
import java.time.Duration;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The production {@link AdvertisedSubnet}: the prefix is read from the host's interfaces for the advertise address
 * and kept for that address, and read again if the link advertises another one. An address no interface has is asked
 * about again only after {@link #RETRY}, so a fetch does not enumerate the interfaces every time. A prefix shorter
 * than /16 is used all the same, with one WARN for each advertise address, because it makes the subnet check nearly
 * vacuous (ADR-0030).
 */
final class InterfaceSubnet implements AdvertisedSubnet {

    private static final Logger LOG = LoggerFactory.getLogger(InterfaceSubnet.class);
    private static final int WARN_BELOW = 16;

    /** How long an address that no interface has is left before the interfaces are read again. */
    static final Duration RETRY = Duration.ofSeconds(10);

    /** A prefix read for an advertise address. */
    private record Known(InetAddress address, Prefix prefix) {
    }

    private final Supplier<Optional<InetAddress>> advertise;
    private final Function<InetAddress, Optional<Prefix>> reader;
    private final LongSupplier ticker;
    private volatile Known known;
    private volatile Missed missed;

    /** An address no interface had, and when it was looked for. */
    private record Missed(InetAddress address, long at) {
    }

    InterfaceSubnet(Supplier<Optional<InetAddress>> advertise, Function<InetAddress, Optional<Prefix>> reader,
                    LongSupplier ticker) {
        this.advertise = advertise;
        this.reader = reader;
        this.ticker = ticker;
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
        Missed miss = missed;
        long now = ticker.getAsLong();
        if (miss != null && miss.address().equals(address.get()) && now - miss.at() < RETRY.toNanos()) {
            return Optional.empty();
        }
        Optional<Prefix> found = reader.apply(address.get());
        if (found.isPresent()) {
            remember(address.get(), found.get());
        } else {
            missed = new Missed(address.get(), now);
        }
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
