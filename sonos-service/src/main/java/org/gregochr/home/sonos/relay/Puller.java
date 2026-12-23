package org.gregochr.home.sonos.relay;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the one upstream thread of a station does: connect, pull until a cut, and connect again, at once and then
 * after 0.5, 1, 2 and 4 s. Its state belongs to whichever thread is the station's owner; there is only ever one.
 */
final class Puller implements Runnable {

    private static final Logger LOG = LoggerFactory.getLogger(Puller.class);

    /** The shortest silence that counts as a cut, and the longest it can grow to. */
    static final Duration SILENCE_LEAST = Duration.ofMillis(2_500);
    static final Duration SILENCE_MOST = Duration.ofSeconds(8);
    /** How long connecting and reading the head may take. */
    static final Duration OPEN = Duration.ofSeconds(3);

    private static final List<Duration> DELAYS = List.of(Duration.ZERO, Duration.ofMillis(500),
        Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4));
    /** A connection that brought new audio and lasted this long starts the schedule again. */
    private static final Duration SOUND_CONNECTION = Duration.ofSeconds(2);

    private final Station station;
    private final Upstream upstream;
    private final LongSupplier ticker;
    private long longestGap;
    private int failures;

    Puller(Station station, Upstream upstream, LongSupplier ticker) {
        this.station = station;
        this.upstream = upstream;
        this.ticker = ticker;
    }

    @Override
    public void run() {
        try {
            while (station.carryOn()) {
                connect();
                station.pause(DELAYS.get(Math.min(failures, DELAYS.size() - 1)));
                failures++;
            }
        } finally {
            station.ownerEnded();
        }
    }

    /**
     * How long the next read may bring nothing. A station not yet judged gets the longest, so that a long gap that
     * is normal for it is seen to end and learnt; a new connection that has sent nothing yet gets the shortest.
     */
    private Duration patience(boolean received) {
        if (station.verdict() == Verdict.PENDING) {
            return SILENCE_MOST;
        }
        return received ? threshold() : SILENCE_LEAST;
    }

    /** The silence that counts as a cut: three times the longest normal gap, within its bounds. */
    Duration threshold() {
        Duration thrice = Duration.ofNanos(longestGap).multipliedBy(3);
        if (thrice.compareTo(SILENCE_LEAST) < 0) {
            return SILENCE_LEAST;
        }
        return thrice.compareTo(SILENCE_MOST) > 0 ? SILENCE_MOST : thrice;
    }

    private void gap(long nanos) {
        if (nanos > longestGap) {
            longestGap = nanos;
            station.silenceLimit(threshold());
        }
    }

    private void connect() {
        long began = ticker.getAsLong();
        long before = station.audioNanos();
        try (Upstream.Stream stream = upstream.open(station.address(), Deadline.after(ticker, OPEN))) {
            if (station.attach(stream)) {
                pull(stream);
            }
        } catch (UnsuitableException e) {
            // Only before anything has been judged; a station that has played is just tried again.
            station.judge(Verdict.UNSUITABLE);
        } catch (IOException e) {
            // A cut, a refusal or an unreachable host: all are tried again. Nothing of them is kept, since it
            // could carry the address.
        } catch (RuntimeException e) {
            // Tried again too, but it is a fault of ours: only its type is told, never its text.
            LOG.warn("A relayed station's connection failed unexpectedly: {}", e.getClass().getSimpleName());
        } finally {
            station.detach();
            settle(before, began);
        }
    }

    /** Starts the delays again after a connection that added audio and lasted. */
    private void settle(long audioBefore, long began) {
        if (station.audioNanos() > audioBefore && ticker.getAsLong() - began >= SOUND_CONNECTION.toNanos()) {
            failures = 0;
        }
    }

    private void pull(Upstream.Stream stream) throws IOException {
        if (stream.status() != StreamRules.OK) {
            return;
        }
        if (!StreamRules.suitableHead(stream)) {
            station.judge(Verdict.UNSUITABLE);
            return;
        }
        String type = StreamRules.mediaType(stream.contentType());
        if (station.holdsAudio() && !StreamRules.sameCodec(type, station.contentType().orElse(type))) {
            // Its frames cannot follow the ones held: a failed connection, so that the silence goes on.
            return;
        }
        station.contentType(type);
        Connection connection = new Connection(station, ticker, stream.metadataInterval());
        byte[] block = new byte[16_384];
        long lastData = 0;
        boolean any = false;
        while (station.wanted()) {
            int count = stream.read(block, patience(any));
            if (count < 0) {
                return;
            }
            long now = ticker.getAsLong();
            if (any && count > 0) {
                gap(now - lastData);
            }
            any |= count > 0;
            lastData = now;
            connection.accept(block, count);
        }
    }
}
