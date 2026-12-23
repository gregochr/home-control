package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** One connection's join: where its titles land when the join and they come in the same read. */
class ConnectionJoinTest {

    private static final int FRAME = Codec.AAC.length();
    private static final int INTERVAL = 1_000;
    private static final byte[] AUDIO = Frames.audio(Codec.AAC, 1, 100);
    /** The audio held, and where the replay starts. */
    private static final int HELD = 13_000;
    private static final int FROM = 4_000;

    private final Rig rig = new Rig();

    @AfterEach
    void stop() {
        rig.close();
    }

    /** The audio with a block after each thousand bytes: the title given for that block, or an empty one. */
    private static byte[] coded(byte[] audio, String... titles) {
        List<byte[]> parts = new ArrayList<>();
        List<byte[]> pieces = Frames.chunks(audio, INTERVAL);
        for (int at = 0; at < pieces.size(); at++) {
            parts.add(pieces.get(at));
            String title = at < titles.length ? titles[at] : null;
            parts.add(Frames.block(title == null ? null : "StreamTitle='" + title + "';"));
        }
        return Frames.join(parts.toArray(byte[][]::new));
    }

    /**
     * Plays 13 kB under the title "Old", then joins a replay that comes in one read, so that the join and every
     * title of it are collected together.
     *
     * @return each change of title as "offset:title"
     */
    private List<String> titlesAfterJoining(String... titles) throws InterruptedException {
        String[] old = new String[HELD / INTERVAL];
        Arrays.fill(old, "Old");
        rig.upstream.connection().metadata(INTERVAL).data(coded(Frames.slice(AUDIO, 0, HELD), old)).end();
        ScriptedUpstream.Connection second = rig.upstream.connection().metadata(INTERVAL)
            .data(coded(Frames.slice(AUDIO, FROM, AUDIO.length), titles));
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        second.awaitParked();
        assertThat(station.held()).isEqualTo(AUDIO);
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        List<String> changes = new ArrayList<>();
        String last = null;
        for (int read = 0; read < AUDIO.length;) {
            Chunk chunk = listener.next(rig.soon()).orElseThrow();
            if (!chunk.title().equals(last)) {
                last = chunk.title();
                changes.add(read + ":" + last);
            }
            read += chunk.audio().length;
        }
        return changes;
    }

    @Test
    void aTitleTheReplayNamedBeforeTheJoinHoldsFromTheJoin() throws InterruptedException {
        // The blocks fall at 5000, 6000, ... of the audio; the join is at 13000.
        assertThat(titlesAfterJoining("New")).containsExactly("0:", INTERVAL + ":Old", HELD + ":New");
    }

    @Test
    void theLastTitleNamedBeforeTheJoinWins() throws InterruptedException {
        assertThat(titlesAfterJoining("Between", "New")).containsExactly("0:", INTERVAL + ":Old", HELD + ":New");
    }

    @Test
    void titlesAfterTheJoinKeepTheirPlaces() throws InterruptedException {
        assertThat(titlesAfterJoining(null, null, null, null, null, null, null, null, null, "Next", null, "Last"))
            .containsExactly("0:", INTERVAL + ":Old",
                (FROM + 10 * INTERVAL) + ":Next", (FROM + 12 * INTERVAL) + ":Last");
    }

    @Test
    void newAudioShorterThanWhatIsMissingIsTakenWholeAndNothingIsLoggedAsAFault() {
        byte[] other = Frames.audio(Codec.AAC, 9, 10);
        rig.upstream.connection().data(Frames.slice(AUDIO, 0, 50 * FRAME)).silence();
        ScriptedUpstream.Connection second = rig.upstream.connection().data(other, Connection.JOIN_TIME);
        Station station = rig.station();
        station.judge(Verdict.SUITABLE);
        try (LogCapture log = new LogCapture(Puller.class)) {
            station.listen(Rig.SPEAKER).orElseThrow();
            second.awaitParked();
            assertThat(station.held()).isEqualTo(Frames.join(Frames.slice(AUDIO, 0, 50 * FRAME), other));
            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void anAnswerWithNoFramesFailsItsJoinWithoutAFault() {
        rig.upstream.connection().data(Frames.slice(AUDIO, 0, 50 * FRAME)).end();
        rig.upstream.connection().data(new byte[Connection.JOIN_BYTES]);
        ScriptedUpstream.Connection third = rig.upstream.connection();
        Station station = rig.station();
        try (LogCapture log = new LogCapture(Puller.class)) {
            station.listen(Rig.SPEAKER).orElseThrow();
            third.awaitParked();
            assertThat(station.failedJoins()).isEqualTo(1);
            assertThat(log.messages()).isEmpty();
        }
    }
}
