package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Whether a station is one that can be relayed (docs/STEP-11.md 3.2, point 3). */
class StationSuitabilityTest {

    private final Rig rig = new Rig();

    @AfterEach
    void stop() {
        rig.close();
    }

    /** Frames of 64 ms: 15.625 of them are a second of audio. */
    private static byte[] frames(int count) {
        return Frames.audio(Codec.AAC, 5, count);
    }

    /** An opening burst and then a number of frames every second, for twenty seconds. */
    private ScriptedUpstream.Connection live(int perSecond) {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(frames(75));
        for (int second = 0; second < 20; second++) {
            connection.data(frames(perSecond), Duration.ofSeconds(1));
        }
        return connection;
    }

    private Verdict judged(ScriptedUpstream.Connection connection) {
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        Eventually.await("a verdict or the end of the script",
            () -> station.verdict() != Verdict.PENDING || connection.isParked());
        return station.verdict();
    }

    @ParameterizedTest(name = "{0} frames a second")
    @CsvSource({"16, SUITABLE", "9, SUITABLE", "30, SUITABLE", "6, UNSUITABLE", "40, UNSUITABLE"})
    void afterTheBurstItMustComeAtAboutTheSpeedItPlays(int perSecond, Verdict expected) {
        assertThat(judged(live(perSecond))).isEqualTo(expected);
    }

    @Test
    void theVerdictWaitsForTheBurstAndTheMeasurement() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(frames(75));
        for (int second = 0; second < 10; second++) {
            connection.data(frames(16), Duration.ofSeconds(1));
        }
        assertThat(judged(connection)).isEqualTo(Verdict.PENDING);
    }

    @Test
    void aWholeFileAtOnceIsUnsuitable() {
        // 700 frames are 44.8 s of audio in no time.
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(frames(75));
        for (int part = 0; part < 9; part++) {
            connection.data(frames(75));
        }
        assertThat(judged(connection)).isEqualTo(Verdict.UNSUITABLE);
    }

    @Test
    void bytesWithNoFramesAreUnsuitable() {
        ScriptedUpstream.Connection connection = rig.upstream.connection();
        for (int part = 0; part < 5; part++) {
            connection.data(new byte[16_000]);
        }
        assertThat(judged(connection)).isEqualTo(Verdict.UNSUITABLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "application/vnd.apple.mpegurl", "audio/ogg", "audio/aacx"})
    void anotherContentTypeIsUnsuitable(String type) {
        assertThat(judged(rig.upstream.connection().type(type).data(frames(20)))).isEqualTo(Verdict.UNSUITABLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"audio/mpeg", "audio/aac", "AUDIO/AACP; charset=x"})
    void theThreeAudioTypesAreRead(String type) {
        ScriptedUpstream.Connection connection = rig.upstream.connection().type(type).data(frames(20));
        Station station = rig.station();
        assertThat(station.awaitAudio(rig.soon())).isTrue();
        connection.awaitParked();
        assertThat(station.verdict()).isEqualTo(Verdict.PENDING);
        assertThat(station.contentType()).contains(StreamRules.mediaType(type));
    }

    @Test
    void anAnswerWithALengthIsUnsuitableAndItsListenersEnd() throws InterruptedException {
        rig.upstream.connection().refused();
        ScriptedUpstream.Connection file = rig.upstream.connection().withLength();
        Station station = rig.station();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        assertThat(station.awaitVerdict(rig.soon())).isEqualTo(Verdict.UNSUITABLE);
        file.awaitClosed();
        assertThat(listener.next(rig.soon())).isEmpty();
        assertThat(listener.ended()).isTrue();
        assertThat(station.listen(Rig.SPEAKER)).isEmpty();
        assertThat(station.awaitAudio(rig.soon())).isFalse();
        assertThat(station.awaitVerdict(rig.soon())).isEqualTo(Verdict.UNSUITABLE);
        assertThat(rig.upstream.opens()).isEqualTo(2);
    }

    @Test
    void anErrorStatusIsTriedAgainAndJudgesNothing() {
        rig.upstream.connection().status(503).data(frames(20));
        ScriptedUpstream.Connection second = rig.upstream.connection().data(frames(20));
        Station station = rig.station();
        assertThat(station.awaitAudio(rig.soon())).isTrue();
        second.awaitParked();
        assertThat(station.verdict()).isEqualTo(Verdict.PENDING);
        assertThat(station.held()).isEqualTo(frames(20));
    }

    @Test
    void aStationThatAnswersAnErrorAndThenRecoversIsJudgedSuitable() {
        rig.upstream.connection().status(503);
        assertThat(judged(live(16))).isEqualTo(Verdict.SUITABLE);
        assertThat(rig.upstream.opens()).isEqualTo(2);
    }

    @Test
    void anAnswerWithNoTypeIsUnsuitable() {
        assertThat(judged(rig.upstream.connection().type(null).data(frames(20)))).isEqualTo(Verdict.UNSUITABLE);
    }

    @Test
    void aTitleIntervalTooLargeIsUnsuitable() {
        assertThat(judged(rig.upstream.connection().metadata(StreamRules.METADATA_INTERVAL_MOST + 1)))
            .isEqualTo(Verdict.UNSUITABLE);
    }

    @Test
    void aStationJudgedSuitableStaysSoWhenALaterAnswerIsNot() {
        live(16).end();
        ScriptedUpstream.Connection wrong = rig.upstream.connection().type("text/html").data(frames(5));
        ScriptedUpstream.Connection after = rig.upstream.connection();
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        wrong.awaitClosed();
        after.awaitParked();
        assertThat(station.verdict()).isEqualTo(Verdict.SUITABLE);
    }

    @Test
    void anUnsuitableAnswerJudgesAtOnceAndIsNotTriedAgain() {
        rig.upstream.connection().unsuitable();
        ScriptedUpstream.Connection second = rig.upstream.connection();
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        Eventually.await("a verdict or another connection",
            () -> station.verdict() != Verdict.PENDING || second.isParked());
        assertThat(station.verdict()).isEqualTo(Verdict.UNSUITABLE);
        assertThat(rig.upstream.opens()).isEqualTo(1);
    }

    @Test
    void afterASuitableVerdictAnUnsuitableAnswerIsOnlyAFailedConnection() {
        live(16).end();
        rig.upstream.connection().unsuitable();
        ScriptedUpstream.Connection third = rig.upstream.connection();
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        third.awaitParked();
        assertThat(station.verdict()).isEqualTo(Verdict.SUITABLE);
    }
}
