package org.gregochr.home.sonos.relay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * What one upstream connection's audio does on its way into the ring. A connection that follows held audio is first
 * collected until the join is found; one that follows nothing goes straight in and is watched for its pace.
 */
final class Connection implements IcyReader.Sink {

    /** The most of a new connection looked through for the join, and the longest. */
    static final int JOIN_BYTES = 1_048_576;
    static final Duration JOIN_TIME = Duration.ofSeconds(3);

    private record Title(int at, String text) {
    }

    private static final class Collected extends ByteArrayOutputStream {

        byte[] buffer() {
            return buf;
        }
    }

    private final Station station;
    private final LongSupplier ticker;
    private final IcyReader icy;
    private final long opened;
    private final Pace pace;
    private final List<Title> titles = new ArrayList<>();
    private Collected collected;
    private JoinFinder finder;
    /** Titles the ring has already left behind, not told again until the replay has said something else. */
    private Set<String> behind = Set.of();

    Connection(Station station, LongSupplier ticker, int metadataInterval) {
        this(station, ticker, metadataInterval, JoinFinder::new);
    }

    Connection(Station station, LongSupplier ticker, int metadataInterval, Function<byte[], JoinFinder> finders) {
        this.station = station;
        this.ticker = ticker;
        this.icy = new IcyReader(metadataInterval, this);
        if (station.holdsAudio()) {
            collected = new Collected();
            finder = finders.apply(station.held());
        }
        // Read only now, so that building the finder does not use up the time allowed for the join.
        this.opened = ticker.getAsLong();
        this.pace = new Pace(station.audioNanos(), opened);
    }

    void accept(byte[] data, int count) throws IOException {
        icy.feed(data, count);
        if (collected != null) {
            join();
        } else if (station.verdict() == Verdict.PENDING) {
            pace.judge(station.audioNanos(), ticker.getAsLong(), count).ifPresent(station::judge);
        }
    }

    @Override
    public void audio(byte[] data, int from, int length) {
        if (collected != null) {
            collected.write(data, from, length);
        } else {
            station.append(data, from, length);
        }
    }

    @Override
    public void title(String title) {
        if (collected != null) {
            titles.add(new Title(collected.size(), title));
        } else {
            tell(title);
        }
    }

    private void tell(String title) {
        if (!behind.contains(title)) {
            behind = Set.of();
            station.title(title);
        }
    }

    private void join() throws IOException {
        byte[] data = collected.buffer();
        int size = collected.size();
        int at = finder.find(data, size);
        if (at >= 0) {
            behind = station.titlesReplaced(at);
            appendFrom(data, at, size);
        } else if (size >= JOIN_BYTES || ticker.getAsLong() - opened >= JOIN_TIME.toNanos()) {
            continueByTime(data, size);
        }
    }

    /** No match: carries on at the whole frame nearest to where elapsed time says the audio should be. */
    private void continueByTime(byte[] data, int size) throws IOException {
        int at = Splice.position(data, size, station.silence().toNanos());
        station.joinFailed();
        if (at < 0) {
            throw new IOException("The station's audio holds no frames");
        }
        station.dropPartialFrame();
        appendFrom(data, at, size);
    }

    /** Puts the collected audio from an offset into the ring: the title in force there, then each later one. */
    private void appendFrom(byte[] data, int from, int size) {
        collected = null;
        finder = null;
        int done = from;
        String inForce = null;
        for (Title title : titles) {
            if (title.at() <= from) {
                inForce = title.text();
                continue;
            }
            inForce = tellIfAny(inForce);
            station.append(data, done, title.at() - done);
            tell(title.text());
            done = title.at();
        }
        tellIfAny(inForce);
        station.append(data, done, size - done);
        titles.clear();
    }

    private String tellIfAny(String title) {
        if (title != null) {
            tell(title);
        }
        return null;
    }
}
