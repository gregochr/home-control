package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.upnp.link.SsdpChannel;

/**
 * An {@link SsdpChannel} for tests, driven by a {@link ManualClock} (the deadlines it is given must be on that
 * clock's ticker). Replies are scheduled at an offset from the
 * moment the channel was made; {@link #receive} moves the clock to the reply (or to {@code until} if none is due), so
 * a whole search runs instantly and in a fixed order.
 */
public final class FakeSsdpChannel implements SsdpChannel {

    private record Scheduled(Instant at, Packet packet) {
    }

    private final ManualClock clock;
    private final Instant origin;
    private final List<Scheduled> replies = new ArrayList<>();
    private final List<Instant> sends = new ArrayList<>();
    private IOException sendFailure;
    private IOException receiveFailure;
    private boolean interrupt;
    private boolean closed;

    public FakeSsdpChannel(ManualClock clock) {
        this.clock = clock;
        this.origin = clock.instant();
    }

    /** Schedules a datagram to arrive at an offset from the channel's creation. */
    public FakeSsdpChannel reply(Duration offset, InetAddress source, String text) {
        replies.add(new Scheduled(origin.plus(offset), new Packet(source, text)));
        replies.sort((a, b) -> a.at().compareTo(b.at()));
        return this;
    }

    public FakeSsdpChannel failSend(IOException failure) {
        this.sendFailure = failure;
        return this;
    }

    public FakeSsdpChannel failReceive(IOException failure) {
        this.receiveFailure = failure;
        return this;
    }

    public FakeSsdpChannel interruptOnReceive() {
        this.interrupt = true;
        return this;
    }

    /** The moments each M-SEARCH was sent, as offsets from the channel's creation. */
    public List<Duration> sendOffsets() {
        return sends.stream().map(at -> Duration.between(origin, at)).toList();
    }

    public boolean closed() {
        return closed;
    }

    @Override
    public void send(byte[] datagram) throws IOException {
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
        if (!replies.isEmpty() && !replies.get(0).at().isAfter(until)) {
            Scheduled next = replies.remove(0);
            if (next.at().isAfter(clock.instant())) {
                clock.advance(Duration.between(clock.instant(), next.at()));
            }
            return Optional.of(next.packet());
        }
        if (until.isAfter(clock.instant())) {
            clock.advance(Duration.between(clock.instant(), until));
        }
        return Optional.empty();
    }

    @Override
    public void close() {
        closed = true;
    }
}
