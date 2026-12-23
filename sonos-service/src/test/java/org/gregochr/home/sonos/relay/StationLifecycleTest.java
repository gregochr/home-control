package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.relay.Frames.Codec;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** When a station opens, stays open, reconnects and stops, and what it tells of itself. */
class StationLifecycleTest {

    private static final byte[] SOME = Frames.audio(Codec.AAC, 3, 20);

    private final Rig rig = new Rig();

    @AfterEach
    void stop() {
        rig.close();
    }

    private static Duration since(List<Long> ticks, int at) {
        return Duration.ofNanos(ticks.get(at) - ticks.get(at - 1));
    }

    @Test
    void theUpstreamStaysOpenForSixtySecondsAfterTheLastListener() {
        ScriptedUpstream.Gate at59 = new ScriptedUpstream.Gate();
        ScriptedUpstream.Gate at60 = new ScriptedUpstream.Gate();
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME).gate(at59).data(SOME)
            .gate(at60).data(SOME);
        Station station = rig.station();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        at59.awaitReached();
        listener.close();
        rig.ticker.advance(Duration.ofSeconds(59));
        at59.release();
        at60.awaitReached();
        assertThat(connection.isClosed()).isFalse();
        rig.ticker.advance(Duration.ofSeconds(1));
        at60.release();
        connection.awaitClosed();
        rig.awaitStopped(station);
        assertThat(rig.upstream.opens()).isEqualTo(1);
    }

    @Test
    void aStationIsListeningOnlyWhileASpeakerIsBeingServed() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME);
        Station station = rig.station();
        assertThat(station.listening()).isFalse();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        connection.awaitParked();

        assertThat(station.listening()).isTrue();
        listener.close();

        assertThat(station.listening()).isFalse();
    }

    @Test
    void aListenerJoiningAsTheLingerRunsOutKeepsTheSameConnection() {
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME).gate(gate).data(SOME);
        Station station = rig.station();
        Listener first = station.listen(Rig.SPEAKER).orElseThrow();
        gate.awaitReached();
        first.close();
        rig.ticker.advance(Duration.ofSeconds(61));
        station.listen(Rig.SPEAKER).orElseThrow();
        gate.release();
        connection.awaitParked();
        assertThat(rig.upstream.opens()).isEqualTo(1);
    }

    @Test
    void aListenerJoiningWhileTheThreadIsStoppingNeverMakesASecondUpstreamAtOnce() {
        ScriptedUpstream.Gate read = new ScriptedUpstream.Gate();
        ScriptedUpstream.Gate closing = new ScriptedUpstream.Gate();
        rig.upstream.connection().closingAt(closing).data(SOME).gate(read).data(SOME);
        ScriptedUpstream.Connection second = rig.upstream.connection().data(SOME);
        Station station = rig.station();
        Listener first = station.listen(Rig.SPEAKER).orElseThrow();
        read.awaitReached();
        first.close();
        rig.ticker.advance(Duration.ofSeconds(61));
        read.release();
        // The thread has given up and is closing its connection.
        closing.awaitReached();
        station.listen(Rig.SPEAKER).orElseThrow();
        closing.release();
        second.awaitParked();
        assertThat(rig.upstream.opens()).isEqualTo(2);
        assertThat(rig.upstream.mostAtOnce()).isEqualTo(1);
    }

    @Test
    void aStationThatHasStoppedOpensAgainForTheNextListener() {
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        rig.upstream.connection().data(SOME).gate(gate).data(SOME);
        ScriptedUpstream.Connection second = rig.upstream.connection().data(SOME);
        Station station = rig.station();
        Listener first = station.listen(Rig.SPEAKER).orElseThrow();
        gate.awaitReached();
        first.close();
        rig.ticker.advance(Duration.ofSeconds(61));
        gate.release();
        rig.awaitStopped(station);
        station.listen(Rig.SPEAKER).orElseThrow();
        second.awaitParked();
        // The old audio is not kept: the new run holds only its own.
        assertThat(station.held()).isEqualTo(SOME);
        assertThat(station.failedJoins()).isZero();
        assertThat(rig.upstream.mostAtOnce()).isEqualTo(1);
    }

    @Test
    void reconnectsAtOnceAndThenAfterHalfOneTwoAndFourSeconds() {
        for (int refused = 0; refused < 7; refused++) {
            rig.upstream.connection().refused();
        }
        ScriptedUpstream.Connection last = rig.upstream.connection().data(SOME);
        rig.station().listen(Rig.SPEAKER).orElseThrow();
        last.awaitParked();
        List<Long> ticks = rig.upstream.openTicks();
        assertThat(List.of(since(ticks, 1), since(ticks, 2), since(ticks, 3), since(ticks, 4), since(ticks, 5),
            since(ticks, 6), since(ticks, 7))).containsExactly(Duration.ZERO, Duration.ofMillis(500),
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(4),
                Duration.ofSeconds(4));
    }

    @Test
    void aSoundConnectionStartsTheScheduleAgain() {
        rig.upstream.connection().refused();
        rig.upstream.connection().refused();
        rig.upstream.connection().refused();
        rig.upstream.connection().data(SOME).data(Frames.audio(Codec.AAC, 4, 5), Duration.ofSeconds(2)).end();
        ScriptedUpstream.Connection next = rig.upstream.connection();
        rig.station().listen(Rig.SPEAKER).orElseThrow();
        next.awaitParked();
        List<Long> ticks = rig.upstream.openTicks();
        assertThat(since(ticks, 4)).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void theSilenceThatCountsAsACutIsThreeTimesTheLongestGapWithinItsBounds() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME)
            .data(SOME, Duration.ofMillis(100)).data(SOME, Duration.ofSeconds(2)).data(SOME)
            .data(SOME, Duration.ofSeconds(5));
        Station station = rig.station();
        station.judge(Verdict.SUITABLE);
        station.listen(Rig.SPEAKER).orElseThrow();
        connection.awaitParked();
        assertThat(rig.upstream.timeouts()).containsExactly(Duration.ofMillis(2_500), Duration.ofMillis(2_500),
            Duration.ofMillis(2_500), Duration.ofSeconds(6), Duration.ofSeconds(6), Duration.ofSeconds(8));
    }

    @Test
    void audioFlowsUntilTheSilenceThatCountsAsACut() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME);
        Station station = rig.station();
        assertThat(station.awaitAudio(rig.soon())).isTrue();
        connection.awaitParked();
        rig.ticker.advance(Duration.ofMillis(2_499));
        assertThat(station.flowing()).isTrue();
        assertThat(station.silence()).isEqualTo(Duration.ofMillis(2_499));
        rig.ticker.advance(Duration.ofMillis(1));
        assertThat(station.flowing()).isFalse();
        assertThat(station.silence()).isEqualTo(Duration.ofMillis(2_500));
    }

    @Test
    void bytesThatAreNotFramesAreNoAudioAndTheWaitForItEnds() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(new byte[4_000],
            Duration.ofSeconds(2));
        Station station = rig.station();
        assertThat(station.awaitAudio(rig.soon())).isFalse();
        connection.awaitParked();
        assertThat(station.flowing()).isFalse();
        assertThat(station.silence()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void awaitingAudioAloneOpensTheStationAndItLingers() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().data(SOME);
        assertThat(rig.station().awaitAudio(rig.soon())).isTrue();
        connection.awaitParked();
        assertThat(connection.isClosed()).isFalse();
    }

    @Test
    void atMostFourStationsPullAtOnce() {
        List<Station> four = List.of(rig.station(), rig.station(), rig.station(), rig.station());
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        rig.upstream.connection().data(SOME).gate(gate);
        Listener first = four.getFirst().listen(Rig.SPEAKER).orElseThrow();
        gate.awaitReached();
        four.stream().skip(1).forEach(station -> station.listen(Rig.SPEAKER).orElseThrow());
        Station fifth = rig.station();
        assertThat(fifth.refused()).isFalse();
        assertThat(fifth.listen(Rig.SPEAKER)).isEmpty();
        assertThat(fifth.refused()).isTrue();
        assertThat(fifth.awaitAudio(rig.soon())).isFalse();
        first.close();
        rig.ticker.advance(Duration.ofSeconds(61));
        gate.release();
        rig.awaitStopped(four.getFirst());
        assertThat(fifth.listen(Rig.SPEAKER)).isPresent();
        assertThat(fifth.refused()).isFalse();
    }

    @Test
    void closingEndsTheUpstreamAndTheListenersAndNothingOpensAfter() throws InterruptedException {
        // Deaf to interrupts, so that only closing the stream ends its read.
        ScriptedUpstream.Connection connection = rig.upstream.connection().deaf().data(SOME);
        Station station = rig.station();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        connection.awaitParked();
        rig.stations.close();
        assertThat(connection.isClosed()).isTrue();
        assertThat(listener.next(rig.soon())).isEmpty();
        assertThat(listener.ended()).isTrue();
        assertThat(station.listen(Rig.SPEAKER)).isEmpty();
        assertThat(rig.station().listen(Rig.SPEAKER)).isEmpty();
        // Closed is not the same as turned away for want of a place.
        assertThat(station.refused()).isFalse();
        assertThat(rig.upstream.opens()).isEqualTo(1);
    }

    @Test
    void closingDuringAReconnectDelayEndsTheThreadAndOpensNothingMore() {
        rig.holdDelays = true;
        rig.upstream.connection().refused();
        rig.upstream.connection().refused();
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        // The second open is at once; after it the thread waits half a second that never passes.
        Eventually.await("two opens", () -> rig.upstream.opens() == 2);
        station.close();
        rig.awaitStopped(station);
        assertThat(rig.upstream.opens()).isEqualTo(2);
    }

    @Test
    void closingWhileAnAddressIsBeingOpenedClosesWhatItGets() throws InterruptedException {
        ScriptedUpstream.Gate opening = new ScriptedUpstream.Gate();
        // Were it pulled after all, its length would judge the station unsuitable.
        ScriptedUpstream.Connection connection = rig.upstream.connection().openingAt(opening).withLength();
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        opening.awaitReached();
        station.close();
        opening.release();
        connection.awaitClosed();
        assertThat(station.verdict()).isEqualTo(Verdict.PENDING);
        assertThat(station.contentType()).isEmpty();
    }

    @Test
    void closingDoesNotWaitForEverForAThreadThatWillNotStop() {
        CountDownLatch release = new CountDownLatch(1);
        ScriptedUpstream.Gate reading = new ScriptedUpstream.Gate();
        rig.upstream.connection().then((connection, into, timeout) -> {
            reading.release();
            while (release.getCount() > 0) {
                Thread.onSpinWait();
            }
            return -1;
        });
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        Eventually.await("the read", () -> !rig.upstream.timeouts().isEmpty());
        try (LogCapture log = new LogCapture(Stations.class)) {
            station.close();
            assertThat(log.messages()).containsExactly("A relayed station's thread did not stop in time");
        } finally {
            release.countDown();
        }
    }

    @Test
    void anInterruptedCloseOrWaitKeepsTheInterrupt() {
        rig.upstream.connection().data(new byte[10]);
        Station station = rig.station();
        rig.holdDelays = true;
        Thread.currentThread().interrupt();
        assertThat(station.awaitAudio(rig.soon())).isFalse();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        station.close();
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void aThreadThatDiesGivesTheStationUpAndTheNextListenerStartsAnother() {
        rig.upstream.connection().then((connection, into, timeout) -> {
            throw new AssertionError("a fault no code of ours should catch");
        });
        ScriptedUpstream.Connection second = rig.upstream.connection().data(SOME);
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        rig.awaitStopped(station);
        Eventually.await("the slot back", () -> station.listen(Rig.SPEAKER).isPresent() && rig.upstream.opens() > 1);
        second.awaitParked();
        assertThat(station.held()).isEqualTo(SOME);
    }

    @Test
    void anUnreachableStationThatOnlyWasAskedForIsGivenUpAfterSixtySeconds() {
        for (int refused = 0; refused < 30; refused++) {
            rig.upstream.connection().refused();
        }
        long began = rig.ticker.getAsLong();
        Station station = rig.station();
        assertThat(station.awaitAudio(rig.soon())).isFalse();
        rig.awaitStopped(station);
        Eventually.await("the end", () -> rig.ticker.getAsLong() - began >= Station.LINGER.toNanos());
        // 0, 0, 0.5, 1.5, 3.5 and then every 4 s up to 59.5: nothing at or after 60 s.
        assertThat(rig.upstream.opens()).isEqualTo(19);
        assertThat(rig.ticker.getAsLong() - began).isEqualTo(Station.LINGER.toNanos());
    }

    @Test
    void itRemembersWhoConnectedSinceWhenAndHowEachEnded() throws InterruptedException {
        InetAddress other = Ip.v6(2);
        Station station = rig.station();
        long before = rig.ticker.getAsLong();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        assertThat(station.connectedSince(Rig.SPEAKER, before)).isTrue();
        assertThat(station.connectedSince(Rig.SPEAKER, before + 1)).isFalse();
        assertThat(station.connectedSince(other, before)).isFalse();
        listener.close(EndReason.WRITE_STUCK);
        listener.close(EndReason.CLIENT_CLOSED);
        assertThat(station.endings()).containsExactly(new Ending(Rig.SPEAKER, EndReason.WRITE_STUCK, before));
    }

    @Test
    void theAddressIsPassedToTheUpstreamAndNeverShown() {
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        Eventually.await("the open", () -> !rig.upstream.addresses().isEmpty());
        assertThat(rig.upstream.addresses().getFirst()).isEqualTo(Rig.ADDRESS);
        assertThat(Rig.ADDRESS.toString()).isEqualTo("StationAddress[redacted]");
        assertThat(station.toString()).doesNotContain("station.example.com", "sEcReT");
    }

    @Test
    void anUnexpectedFaultIsTriedAgainAndLoggedByItsTypeOnly() {
        rig.upstream.connection().then((connection, into, timeout) -> {
            throw new IllegalStateException(Rig.ADDRESS.url());
        });
        ScriptedUpstream.Connection second = rig.upstream.connection().data(SOME);
        try (LogCapture log = new LogCapture(Puller.class)) {
            rig.station().listen(Rig.SPEAKER).orElseThrow();
            second.awaitParked();
            assertThat(log.messages())
                .containsExactly("A relayed station's connection failed unexpectedly: IllegalStateException");
            assertThat(log.everything().toString()).doesNotContain("sEcReT", "station.example.com");
        }
    }

    @Test
    void aStationNotYetJudgedWaitsLongEnoughToLearnALongGap() {
        ScriptedUpstream.Connection connection = rig.upstream.connection();
        for (int block = 0; block < 8; block++) {
            connection.after(Duration.ofSeconds(3), Frames.audio(Codec.AAC, block, 47));
        }
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        Eventually.await("a verdict or a second connection",
            () -> station.verdict() != Verdict.PENDING || rig.upstream.opens() > 1);
        assertThat(station.verdict()).isEqualTo(Verdict.SUITABLE);
        assertThat(rig.upstream.opens()).isEqualTo(1);
    }

    @Test
    void aNewConnectionThatHasSentNothingIsGivenTheShortestTime() {
        rig.upstream.connection().data(SOME).data(SOME, Duration.ofSeconds(2)).end();
        ScriptedUpstream.Connection second = rig.upstream.connection().data(SOME);
        Station station = rig.station();
        station.judge(Verdict.SUITABLE);
        station.listen(Rig.SPEAKER).orElseThrow();
        second.awaitParked();
        assertThat(rig.upstream.timeouts()).containsExactly(Duration.ofMillis(2_500), Duration.ofMillis(2_500),
            Duration.ofSeconds(6), Duration.ofMillis(2_500), Duration.ofSeconds(6));
    }

    @Test
    void aLongGapIsNotCarriedIntoTheStationsNextRun() {
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        rig.upstream.connection().data(SOME).data(SOME, Duration.ofSeconds(2)).gate(gate);
        ScriptedUpstream.Connection second = rig.upstream.connection().data(SOME);
        Station station = rig.station();
        station.judge(Verdict.SUITABLE);
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        gate.awaitReached();
        listener.close();
        rig.ticker.advance(Duration.ofSeconds(61));
        gate.release();
        rig.awaitStopped(station);
        int before = rig.upstream.timeouts().size();
        station.listen(Rig.SPEAKER).orElseThrow();
        second.awaitParked();
        assertThat(rig.upstream.timeouts().subList(before, rig.upstream.timeouts().size()))
            .containsExactly(Duration.ofMillis(2_500), Duration.ofMillis(2_500));
        rig.ticker.advance(Duration.ofMillis(2_500));
        assertThat(station.flowing()).isFalse();
    }

    @Test
    void theAddressesServedAreThoseWithAConnectionStillOpen() {
        Station station = rig.station();
        InetAddress other = InetAddress.ofLiteral("192.0.2.9");
        Listener first = station.listen(Rig.SPEAKER).orElseThrow();
        Listener again = station.listen(Rig.SPEAKER).orElseThrow();
        Listener partner = station.listen(other).orElseThrow();
        assertThat(station.listeningFrom()).containsExactlyInAnyOrder(Rig.SPEAKER, other);

        first.close();
        partner.close();
        assertThat(station.listeningFrom()).containsExactly(Rig.SPEAKER);

        again.close();
        assertThat(station.listeningFrom()).isEmpty();
        assertThat(station.listening()).isFalse();
    }

    @Test
    void aListenerTurnedAwayByAStationJudgedUnsuitableOrClosedIsNotOneForWantOfAPlace() {
        rig.upstream.connection().withLength();
        Station unsuitable = rig.station();
        assertThat(unsuitable.awaitVerdict(rig.soon())).isEqualTo(Verdict.UNSUITABLE);
        Station closed = rig.station();
        closed.close();

        assertThat(unsuitable.listen(Rig.SPEAKER)).isEmpty();
        assertThat(closed.listen(Rig.SPEAKER)).isEmpty();

        assertThat(unsuitable.refused()).isFalse();
        assertThat(closed.refused()).isFalse();
    }

    @Test
    void aStationWithoutAListenerGoesOnOnlyWhileItIsWithinItsLinger() {
        Station station = rig.station();
        assertThat(station.carryOn()).isTrue();

        rig.ticker.advance(Station.LINGER);

        assertThat(station.carryOn()).isFalse();
    }

    @Test
    void anInterruptedWaitForAudioSaysNoAndKeepsTheInterrupt() {
        rig.upstream.connection();
        Station station = rig.station();
        rig.signalsOnly = true;
        Thread.currentThread().interrupt();

        assertThat(station.awaitAudio(rig.soon())).isFalse();

        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void anInterruptedDelayClosesTheStationAndKeepsTheInterrupt() {
        Station station = rig.station();
        rig.signalsOnly = true;
        Thread.currentThread().interrupt();

        station.pause(Duration.ofSeconds(1));

        assertThat(Thread.interrupted()).isTrue();
        assertThat(station.listen(Rig.SPEAKER)).isEmpty();
    }
}
