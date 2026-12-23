package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Cutting a station's connection and joining the next: what listeners hear is the uncut stream, byte for byte.
 */
class StationJoinTest {

    private static final int INTERVAL = 1_000;
    private static final int PART = 1_500;
    /** How far before the cut the new connection's replay starts. */
    private static final int REPLAY = 45_000;

    private static byte[] coded(byte[] audio, int interval) {
        return interval == 0 ? audio : Frames.icy(audio, interval, "Song");
    }

    /**
     * Plays the stream, cuts after {@code cut} audio bytes, replays from earlier on a second connection, and returns
     * what the ring holds at the end.
     */
    private static byte[] across(byte[] stream, int cut, int interval, boolean closed) {
        try (Rig rig = new Rig()) {
            ScriptedUpstream.Connection first = rig.upstream.connection().metadata(interval)
                .chunks(coded(Frames.slice(stream, 0, cut), interval), PART);
            if (closed) {
                first.end();
            } else {
                first.silence();
            }
            ScriptedUpstream.Connection second = rig.upstream.connection().metadata(interval)
                .chunks(coded(Frames.slice(stream, Math.max(0, cut - REPLAY), stream.length), interval), PART);
            Station station = rig.station();
            station.listen(Rig.SPEAKER).orElseThrow();
            second.awaitParked();
            assertThat(station.failedJoins()).isZero();
            return station.held();
        }
    }

    @ParameterizedTest(name = "{0}, ICY {1}, silence {2}")
    @CsvSource({
        "AAC, false, false", "AAC, true, false", "AAC, false, true", "AAC, true, true",
        "MP3, false, false", "MP3, true, false", "MP3, false, true", "MP3, true, true"})
    void theStreamAcrossACutAtEveryOffsetOfAFrameIsTheUncutStream(Codec codec, boolean icy, boolean silent) {
        // Silence, when there is any, is 20 kB: far longer than the tail compared.
        int quiet = silent ? 20_000 / codec.length() : 0;
        byte[] before = Frames.audio(codec, 1, 150);
        byte[] stream = Frames.join(before, Frames.silence(codec, quiet), Frames.audio(codec, 2, 60));
        // Cuts fall at every offset of one frame: in the silence when there is some, and after it.
        int inside = silent ? before.length + (quiet - 2) * codec.length() : before.length;
        List<Integer> wrong = new ArrayList<>();
        for (int offset = 0; offset < codec.length(); offset++) {
            byte[] held = across(stream, inside + offset, icy ? INTERVAL : 0, offset % 2 == 0);
            if (!java.util.Arrays.equals(held, stream)) {
                wrong.add(offset);
            }
        }
        assertThat(wrong).as("cut offsets whose output differs").isEmpty();
    }

    @ParameterizedTest(name = "{0} bytes after the silence")
    @CsvSource({"0", "1", "100", "4000", "8192", "9000"})
    void aCutJustAfterALongSilenceJoinsExactly(int after) {
        byte[] quiet = Frames.join(Frames.audio(Codec.AAC, 1, 150), Frames.silence(Codec.AAC, 100));
        byte[] stream = Frames.join(quiet, Frames.audio(Codec.AAC, 2, 60));
        assertThat(across(stream, quiet.length + after, 0, false)).isEqualTo(stream);
    }

    @Test
    void theTitleKeepsItsPlaceAcrossACut() throws InterruptedException {
        byte[] audio = Frames.audio(Codec.AAC, 1, 200);
        int cut = 100 * Codec.AAC.length();
        int change = 150 * Codec.AAC.length();
        try (Rig rig = new Rig()) {
            rig.upstream.connection().metadata(INTERVAL)
                .chunks(Frames.icy(Frames.slice(audio, 0, cut), INTERVAL, "Old"), PART).silence();
            byte[] replay = Frames.join(Frames.icy(Frames.slice(audio, cut - 14_000, change), INTERVAL, "Old"),
                Frames.icy(Frames.slice(audio, change, audio.length), INTERVAL, "New"));
            ScriptedUpstream.Connection second = rig.upstream.connection().metadata(INTERVAL);
            ScriptedUpstream.Gate joined = new ScriptedUpstream.Gate();
            second.gate(joined).chunks(replay, PART);
            Station station = rig.station();
            Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
            joined.awaitReached();
            joined.release();
            second.awaitParked();
            StringBuilder titles = new StringBuilder();
            int read = 0;
            int newFrom = -1;
            while (read < audio.length) {
                Chunk chunk = listener.next(rig.soon()).orElseThrow();
                if (!titles.toString().endsWith(chunk.title() + ";")) {
                    titles.append(chunk.title()).append(';');
                    newFrom = "New".equals(chunk.title()) ? read : newFrom;
                }
                read += chunk.audio().length;
            }
            // The audio before the first block has no title yet.
            assertThat(titles).hasToString(";Old;New;");
            // The first title block of the new song is one interval after the change.
            assertThat(newFrom).isEqualTo(change + INTERVAL);
        }
    }

    @Test
    void withNoMatchItCarriesOnAtTheWholeFrameNearestTheElapsedTime() {
        int length = Codec.AAC.length();
        byte[] old = Frames.audio(Codec.AAC, 1, 100);
        byte[] other = Frames.audio(Codec.AAC, 9, 250);
        try (Rig rig = new Rig()) {
            // The cut leaves half a frame at the end, which no frame of another stream may follow.
            rig.upstream.connection().chunks(Frames.slice(old, 0, 99 * length + 77), PART).silence();
            ScriptedUpstream.Connection second = rig.upstream.connection()
                .data(Frames.slice(other, 0, 200 * length))
                .data(Frames.slice(other, 200 * length, 250 * length), Duration.ofSeconds(3));
            Station station = rig.station();
            station.judge(Verdict.SUITABLE);
            station.listen(Rig.SPEAKER).orElseThrow();
            second.awaitParked();
            // 2.5 s of silence and 3 s of looking make 5.5 s missing: 86 frames of 64 ms are the nearest.
            assertThat(station.held()).isEqualTo(Frames.join(Frames.slice(old, 0, 99 * length),
                Frames.slice(other, (250 - 86) * length, 250 * length)));
            assertThat(station.failedJoins()).isEqualTo(1);
        }
    }

    @Test
    void aNewConnectionSilentAtOnceIsDroppedAndTheNextOneJoins() {
        byte[] audio = Frames.audio(Codec.AAC, 1, 150);
        int cut = 90 * Codec.AAC.length() + 3;
        try (Rig rig = new Rig()) {
            rig.upstream.connection().chunks(Frames.slice(audio, 0, cut), PART).silence();
            rig.upstream.connection().silence();
            ScriptedUpstream.Connection third = rig.upstream.connection()
                .chunks(Frames.slice(audio, cut - 14_000, audio.length), PART);
            Station station = rig.station();
            station.judge(Verdict.SUITABLE);
            station.listen(Rig.SPEAKER).orElseThrow();
            third.awaitParked();
            assertThat(station.held()).isEqualTo(audio);
            assertThat(station.failedJoins()).isZero();
            List<Long> ticks = rig.upstream.openTicks();
            // At once after the cut: only the silence itself has passed. Then half a second after the dead one.
            assertThat(Duration.ofNanos(ticks.get(1) - ticks.get(0))).isEqualTo(Puller.SILENCE_LEAST);
            assertThat(Duration.ofNanos(ticks.get(2) - ticks.get(1)))
                .isEqualTo(Puller.SILENCE_LEAST.plusMillis(500));
        }
    }

    @Test
    void cutsDuringReconnectingAndDuringTheJoinLoseNothing() {
        byte[] audio = Frames.audio(Codec.AAC, 1, 150);
        int cut = 90 * Codec.AAC.length() + 3;
        try (Rig rig = new Rig()) {
            rig.upstream.connection().chunks(Frames.slice(audio, 0, cut), PART).end();
            rig.upstream.connection().refused();
            // Cut again before the replay has reached the join.
            rig.upstream.connection().chunks(Frames.slice(audio, cut - 14_000, cut - 9_000), PART).end();
            ScriptedUpstream.Connection fourth = rig.upstream.connection()
                .chunks(Frames.slice(audio, cut - 14_000, audio.length), PART);
            Station station = rig.station();
            station.listen(Rig.SPEAKER).orElseThrow();
            fourth.awaitParked();
            assertThat(station.held()).isEqualTo(audio);
            assertThat(station.failedJoins()).isZero();
        }
    }

    @Test
    void aListenerJoiningInTheMiddleOfACutStartsFifteenSecondsBackAndHearsTheJoin() {
        int length = Codec.AAC.length();
        byte[] audio = Frames.audio(Codec.AAC, 1, 400);
        int cut = 300 * length + 11;
        try (Rig rig = new Rig()) {
            ScriptedUpstream.Gate cutting = new ScriptedUpstream.Gate();
            rig.upstream.connection().chunks(Frames.slice(audio, 0, cut), PART).end();
            ScriptedUpstream.Connection second = rig.upstream.connection().gate(cutting)
                .chunks(Frames.slice(audio, cut - 14_000, audio.length), PART);
            Station station = rig.station();
            station.listen(Rig.SPEAKER).orElseThrow();
            cutting.awaitReached();
            Listener late = station.listen(Rig.SPEAKER).orElseThrow();
            // 15 s is 234 whole frames of 64 ms, counted back from the newest whole frame.
            int from = (300 - 234) * length;
            byte[] early = rig.read(late, 300 * length - from);
            cutting.release();
            second.awaitParked();
            byte[] rest = rig.read(late, audio.length - 300 * length);
            assertThat(Frames.join(early, rest)).isEqualTo(Frames.slice(audio, from, audio.length));
        }
    }

    @Test
    void aNewConnectionThatHoldsNoFramesIsAFailedJoinAndIsDropped() {
        byte[] audio = Frames.audio(Codec.AAC, 1, 150);
        int cut = 90 * Codec.AAC.length();
        try (Rig rig = new Rig()) {
            rig.upstream.connection().chunks(Frames.slice(audio, 0, cut), PART).end();
            rig.upstream.connection().data(new byte[Connection.JOIN_BYTES]).data(audio);
            ScriptedUpstream.Connection third = rig.upstream.connection()
                .chunks(Frames.slice(audio, cut - 14_000, audio.length), PART);
            Station station = rig.station();
            station.listen(Rig.SPEAKER).orElseThrow();
            third.awaitParked();
            assertThat(station.held()).isEqualTo(audio);
            assertThat(station.failedJoins()).isEqualTo(1);
        }
    }

    /** What a listener hears of the titles, each change once. */
    private static String titlesHeard(Rig rig, Listener listener, int bytes) throws InterruptedException {
        StringBuilder titles = new StringBuilder();
        String last = null;
        for (int read = 0; read < bytes;) {
            Chunk chunk = listener.next(rig.soon()).orElseThrow();
            if (!chunk.title().equals(last)) {
                last = chunk.title();
                titles.append(last).append(';');
            }
            read += chunk.audio().length;
        }
        return titles.toString();
    }

    @ParameterizedTest(name = "ring saw the change: {0}")
    @ValueSource(booleans = {true, false})
    void aTitleIsNotToldAgainAfterItWasReplacedButANewOneStillIs(boolean sawIt) throws InterruptedException {
        byte[] audio = Frames.audio(Codec.AAC, 1, 150);
        int cut = 20_000;
        int start = cut - 14_000;
        try (Rig rig = new Rig()) {
            // Either the change came just before the cut, or the block telling of it had not come yet.
            byte[] first = sawIt
                ? Frames.join(Frames.icy(Frames.slice(audio, 0, cut - 2_000), INTERVAL, "Old"),
                    Frames.icy(Frames.slice(audio, cut - 2_000, cut), INTERVAL, "New"))
                : Frames.icy(Frames.slice(audio, 0, cut), INTERVAL, "Old");
            rig.upstream.connection().metadata(INTERVAL).chunks(first, PART).end();
            // The replay's blocks fall elsewhere: it names the new song later than the join, or before it.
            int change = sawIt ? cut + 3_000 : cut - 3_000;
            ScriptedUpstream.Connection second = rig.upstream.connection().metadata(INTERVAL).chunks(Frames.join(
                Frames.icy(Frames.slice(audio, start, change), INTERVAL, "Old"),
                Frames.icy(Frames.slice(audio, change, audio.length), INTERVAL, "New")), PART);
            Station station = rig.station();
            station.listen(Rig.SPEAKER).orElseThrow();
            second.awaitParked();
            Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
            assertThat(titlesHeard(rig, listener, audio.length)).isEqualTo(";Old;New;");
        }
    }

    @Test
    void anAnswerOfAnotherCodecIsAFailedConnectionAndAacpIsTheSameAsAac() {
        byte[] audio = Frames.audio(Codec.AAC, 1, 150);
        int cut = 90 * Codec.AAC.length();
        try (Rig rig = new Rig()) {
            rig.upstream.connection().chunks(Frames.slice(audio, 0, cut), PART).end();
            rig.upstream.connection().type("audio/mpeg").data(Frames.audio(Codec.MP3, 2, 50));
            ScriptedUpstream.Connection third = rig.upstream.connection().type("audio/aacp")
                .chunks(Frames.slice(audio, cut - 14_000, audio.length), PART);
            Station station = rig.station();
            station.listen(Rig.SPEAKER).orElseThrow();
            third.awaitParked();
            assertThat(station.held()).isEqualTo(audio);
            assertThat(station.failedJoins()).isZero();
            assertThat(station.contentType()).contains("audio/aacp");
        }
    }

    @Test
    void anotherCodecLeavesTheTypeAloneAndTheSilenceGrowing() {
        byte[] audio = Frames.audio(Codec.AAC, 1, 90);
        try (Rig rig = new Rig()) {
            rig.upstream.connection().chunks(audio, PART).silence();
            rig.upstream.connection().type("audio/mpeg").data(Frames.audio(Codec.MP3, 2, 50));
            rig.upstream.connection().type("audio/mpeg");
            ScriptedUpstream.Connection fourth = rig.upstream.connection();
            Station station = rig.station();
            station.judge(Verdict.SUITABLE);
            station.listen(Rig.SPEAKER).orElseThrow();
            fourth.awaitParked();
            assertThat(station.held()).isEqualTo(audio);
            assertThat(station.contentType()).contains("audio/aac");
            assertThat(station.silence()).isGreaterThanOrEqualTo(Puller.SILENCE_LEAST.plusMillis(500));
        }
    }

    @Test
    void theTimeForTheJoinStartsWhenTheSearchIsReady() throws IOException {
        byte[] audio = Frames.audio(Codec.AAC, 1, 50);
        try (Rig rig = new Rig()) {
            Station station = rig.station();
            station.append(audio, 0, audio.length);
            Connection connection = new Connection(station, rig.ticker, 0, held -> {
                rig.ticker.advance(Connection.JOIN_TIME);
                return new JoinFinder(held);
            });
            connection.accept(Frames.audio(Codec.AAC, 9, 5), 5 * Codec.AAC.length());
            assertThat(station.failedJoins()).isZero();
        }
    }
}
