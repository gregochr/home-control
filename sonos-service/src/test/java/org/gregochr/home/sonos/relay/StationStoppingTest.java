package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.relay.Frames.Codec;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** How a station's thread is given up and stopped, and what is left of the station after. */
class StationStoppingTest {

    private static final byte[] SOME = Frames.audio(Codec.AAC, 3, 20);

    private final Rig rig = new Rig();
    private final Stuck stuck = new Stuck();

    @AfterEach
    void stop() {
        stuck.close();
        rig.close();
    }

    private Station stuckStation() {
        rig.upstream.connection().then((connection, into, timeout) -> {
            stuck.here();
            return -1;
        });
        Station station = rig.station();
        station.awaitAudio(Deadline.after(rig.ticker, Duration.ZERO));
        stuck.awaitReached();
        return station;
    }

    @Test
    void theLingerCountsFromWhenTheLastListenerLeftNotFromWhenItCame() {
        ScriptedUpstream.Gate kept = new ScriptedUpstream.Gate();
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME).gate(kept).data(SOME);
        Station station = rig.station();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        kept.awaitReached();
        rig.ticker.advance(Duration.ofMinutes(5));
        listener.close();
        rig.ticker.advance(Duration.ofSeconds(59));
        kept.release();
        connection.awaitParked();
        assertThat(connection.isClosed()).isFalse();
        assertThat(rig.stations.pulls(station)).isTrue();
    }

    @Test
    void aListenerKeepsItsStationTryingLongAfterTheLinger() {
        for (int refused = 0; refused < 25; refused++) {
            rig.upstream.connection().refused();
        }
        ScriptedUpstream.Connection last = rig.upstream.connection().data(SOME);
        long began = rig.ticker.getAsLong();
        rig.station().listen(Rig.SPEAKER).orElseThrow();
        last.awaitParked();
        assertThat(rig.upstream.opens()).isEqualTo(26);
        assertThat(Duration.ofNanos(rig.ticker.getAsLong() - began)).isGreaterThan(Station.LINGER);
    }

    @Test
    void aNoToCarryingOnGivesTheStationUpInTheSameStep() {
        Station station = stuckStation();
        assertThat(station.carryOn()).isTrue();
        rig.ticker.advance(Station.LINGER);
        assertThat(station.carryOn()).isFalse();
        assertThat(rig.stations.pulls(station)).isFalse();
    }

    @Test
    void onlyTheStationsOwnThreadEndingGivesItUp() {
        Station station = stuckStation();
        station.ownerEnded();
        assertThat(rig.stations.pulls(station)).isTrue();
    }

    @Test
    void aStoppedStationKeepsNoAudioAndItsNextRunMayBeAnotherCodec() {
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        rig.upstream.connection().data(SOME).gate(gate);
        byte[] mp3 = Frames.audio(Codec.MP3, 4, 20);
        ScriptedUpstream.Connection second = rig.upstream.connection().type("audio/mpeg").data(mp3);
        Station station = rig.station();
        Listener first = station.listen(Rig.SPEAKER).orElseThrow();
        gate.awaitReached();
        first.close();
        rig.ticker.advance(Station.LINGER);
        gate.release();
        rig.awaitStopped(station);
        assertThat(station.held()).isEmpty();
        assertThat(station.silence()).isZero();
        station.listen(Rig.SPEAKER).orElseThrow();
        second.awaitParked();
        assertThat(station.held()).isEqualTo(mp3);
        assertThat(station.contentType()).contains("audio/mpeg");
    }

    @Test
    void theSilenceIsCountedFromTheLastAudioNotFromTheOpening() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME, Duration.ofSeconds(3));
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        connection.awaitParked();
        rig.ticker.advance(Duration.ofSeconds(1));
        assertThat(station.silence()).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void aStationThatHasHeardNothingIsNotFlowingWhateverTheTickerReads() {
        try (Rig early = new Rig(new ManualTicker(1_000))) {
            ScriptedUpstream.Connection connection = early.upstream.connection();
            Station station = early.station();
            station.listen(Rig.SPEAKER).orElseThrow();
            connection.awaitParked();
            assertThat(station.flowing()).isFalse();
        }
    }

    @Test
    void closingEndsAnOpeningThatIsStillWaitingAndSaysNothing() {
        ScriptedUpstream.Gate opening = new ScriptedUpstream.Gate();
        rig.upstream.connection().openingAt(opening);
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        opening.awaitReached();
        try (LogCapture log = new LogCapture(Stations.class)) {
            station.close();
            assertThat(log.messages()).isEmpty();
        }
        rig.awaitStopped(station);
    }

    @Test
    void anInterruptedWaitForAThreadToStopKeepsTheInterrupt() {
        Station station = stuckStation();
        Thread.currentThread().interrupt();
        station.close();
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void aReadThatBringsNothingEndsNoGapAndStartsNone() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().then((self, into, timeout) -> 0)
            .data(SOME, Duration.ofSeconds(2)).then((self, into, timeout) -> {
                rig.ticker.advance(Duration.ofSeconds(2));
                return 0;
            });
        Station station = rig.station();
        station.judge(Verdict.SUITABLE);
        station.listen(Rig.SPEAKER).orElseThrow();
        connection.awaitParked();
        // No gap between two reads of audio has been seen, so the silence that counts stays the least.
        assertThat(rig.upstream.timeouts()).containsOnly(Puller.SILENCE_LEAST).hasSize(4);
    }

    @Test
    void theLearntSilenceIsAlsoHowLongAudioCountsAsFlowing() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME)
            .data(SOME, Duration.ofSeconds(2));
        Station station = rig.station();
        station.judge(Verdict.SUITABLE);
        station.listen(Rig.SPEAKER).orElseThrow();
        connection.awaitParked();
        rig.ticker.advance(Duration.ofMillis(5_999));
        assertThat(station.flowing()).isTrue();
        rig.ticker.advance(Duration.ofMillis(1));
        assertThat(station.flowing()).isFalse();
    }
}
