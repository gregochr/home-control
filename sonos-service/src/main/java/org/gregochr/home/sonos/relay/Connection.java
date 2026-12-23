package org.gregochr.home.sonos.relay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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

    Connection(Station station, LongSupplier ticker, int metadataInterval) {
        this.station = station;
        this.ticker = ticker;
        this.icy = new IcyReader(metadataInterval, this);
        this.opened = ticker.getAsLong();
        this.pace = new Pace(station.audioNanos(), opened);
        if (station.holdsAudio()) {
            collected = new Collected();
            finder = new JoinFinder(station.held());
        }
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
            station.title(title);
        }
    }

    private void join() throws IOException {
        byte[] data = collected.buffer();
        int size = collected.size();
        int at = finder.find(data, size);
        if (at >= 0) {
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

    /** Puts the collected audio from an offset into the ring, each title where it was. */
    private void appendFrom(byte[] data, int from, int size) {
        collected = null;
        finder = null;
        int done = from;
        String before = null;
        for (Title title : titles) {
            if (title.at() <= from) {
                before = title.text();
                continue;
            }
            before = announce(before);
            station.append(data, done, title.at() - done);
            station.title(title.text());
            done = title.at();
        }
        announce(before);
        station.append(data, done, size - done);
        titles.clear();
    }

    private String announce(String title) {
        if (title != null) {
            station.title(title);
        }
        return null;
    }
}
