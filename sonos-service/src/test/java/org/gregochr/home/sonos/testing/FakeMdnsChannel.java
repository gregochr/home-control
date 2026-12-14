package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.upnp.link.AdvertisedSubnet;
import org.gregochr.home.sonos.upnp.link.MdnsChannel;

/**
 * An {@link MdnsChannel} for tests, driven by a {@link ManualClock} (the deadlines it is given must be on that clock's
 * ticker). Packets are scheduled at an offset from the moment the channel was made; {@link #receive} moves the clock to
 * the packet (or to {@code until} if none is due), so a whole round runs instantly and in a fixed order.
 */
public final class FakeMdnsChannel implements MdnsChannel {

    private record Scheduled(Instant at, Packet packet) {
    }

    /** The network of the documentation range the fake sources use. */
    public static final AdvertisedSubnet.Prefix DOCUMENTATION_NETWORK =
        new AdvertisedSubnet.Prefix((Inet4Address) Ip.doc(0), 24);

    private final ManualClock clock;
    private final Instant origin;
    private final List<Scheduled> packets = new ArrayList<>();
    private final List<Instant> sends = new ArrayList<>();
    private AdvertisedSubnet.Prefix network = DOCUMENTATION_NETWORK;
    private IOException sendFailure;
    private IOException receiveFailure;
    private boolean interrupt;
    private boolean closed;
    private Duration stall = Duration.ZERO;

    public FakeMdnsChannel(ManualClock clock) {
        this.clock = clock;
        this.origin = clock.instant();
    }

    /** Schedules a datagram to arrive at an offset from the channel's creation. */
    public FakeMdnsChannel packet(Duration offset, InetSocketAddress source, byte[] bytes) {
        packets.add(new Scheduled(origin.plus(offset), new Packet(source, bytes)));
        packets.sort((a, b) -> a.at().compareTo(b.at()));
        return this;
    }

    public FakeMdnsChannel onNetwork(AdvertisedSubnet.Prefix prefix) {
        this.network = prefix;
        return this;
    }

    public FakeMdnsChannel failSend(IOException failure) {
        this.sendFailure = failure;
        return this;
    }

    public FakeMdnsChannel failReceive(IOException failure) {
        this.receiveFailure = failure;
        return this;
    }

    public FakeMdnsChannel interruptOnReceive() {
        this.interrupt = true;
        return this;
    }

    /**
     * Makes the next receive that waits out its moment come back late, as a socket does when its timeout is rounded
     * up or the thread is scheduled late: the clock ends that long past the moment it was asked to wait until.
     */
    public FakeMdnsChannel stallOnNextReceive(Duration overrun) {
        this.stall = overrun;
        return this;
    }

    /** The moments each query was sent, as offsets from the channel's creation. */
    public List<Duration> sendOffsets() {
        return sends.stream().map(at -> Duration.between(origin, at)).toList();
    }

    public boolean closed() {
        return closed;
    }

    @Override
    public void sendQuery() throws IOException {
        if (sendFailure != null) {
            throw sendFailure;
        }
        sends.add(clock.instant());
    }

    @Override
    public Optional<Packet> receive(Deadline deadline) throws IOException, InterruptedException {
        if (receiveFailure != null) {
            throw receiveFailure;
        }
        if (interrupt) {
            throw new InterruptedException("interrupted");
        }
        Instant until = clock.momentOf(deadline).orElseThrow();
        if (!packets.isEmpty() && !packets.get(0).at().isAfter(until)) {
            Scheduled next = packets.remove(0);
            if (next.at().isAfter(clock.instant())) {
                clock.advance(Duration.between(clock.instant(), next.at()));
            }
            return Optional.of(next.packet());
        }
        if (until.isAfter(clock.instant())) {
            clock.advance(Duration.between(clock.instant(), until));
        }
        if (!stall.isZero()) {
            clock.advance(stall);
            stall = Duration.ZERO;
        }
        return Optional.empty();
    }

    @Override
    public AdvertisedSubnet.Prefix network() {
        return network;
    }

    @Override
    public void close() {
        closed = true;
    }
}
