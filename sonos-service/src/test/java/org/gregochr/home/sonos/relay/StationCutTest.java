package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.relay.Frames.Codec;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What a station tells of the cuts of its connection (docs/STEP-13.md section 6). */
class StationCutTest {

    private static final int PART = 1_500;
    private static final int FRAME = Codec.AAC.length();
    /** How far before a cut the next connection's replay starts. */
    private static final int REPLAY = 14_000;
    private static final int CUT = 90 * FRAME;
    private static final byte[] AUDIO = Frames.audio(Codec.AAC, 1, 200);
    private static final byte[] BEFORE = Frames.slice(AUDIO, 0, CUT);
    /** The replay alone: nothing in it is new. */
    private static final byte[] OLD = Frames.slice(AUDIO, CUT - REPLAY, CUT);
    private static final byte[] ON = Frames.slice(AUDIO, CUT - REPLAY, AUDIO.length);

    private static final InetAddress OTHER = Ip.v4(192, 0, 2, 7);

    private final Rig rig = new Rig();

    @AfterEach
    void stop() {
        rig.close();
    }

    private Station playing() {
        Station station = rig.station();
        station.judge(Verdict.SUITABLE);
        return station;
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"end", "reset", "silence"})
    void aCutStartsWithTheLastAudioHoweverItIsNoticed(String how) {
        ScriptedUpstream.Gate again = new ScriptedUpstream.Gate();
        ScriptedUpstream.Connection first = rig.upstream.connection().chunks(BEFORE, PART);
        switch (how) {
            case "end" -> first.end();
            case "reset" -> first.then((connection, into, timeout) -> {
                throw new SocketException("reset");
            });
            default -> first.silence();
        }
        rig.upstream.connection().gate(again).chunks(ON, PART);
        Station station = playing();
        long appended = rig.ticker.getAsLong();

        station.listen(Rig.SPEAKER).orElseThrow();
        again.awaitReached();

        assertThat(rig.stations.openCuts()).containsExactly(
            new Cut(1L, 1, appended, OptionalLong.empty(), true, Set.of(Rig.SPEAKER)));
        assertThat(rig.stations.takeCuts().cuts()).isEmpty();
        again.release();
    }

    @Test
    void itEndsOnlyWithNewAudioNotWithTheReplayOfTheOld() {
        rig.upstream.connection().chunks(BEFORE, PART).end();
        rig.upstream.connection().chunks(OLD, PART).end();
        ScriptedUpstream.Connection third = rig.upstream.connection().data(ON, Duration.ofSeconds(4));
        Station station = playing();
        long began = rig.ticker.getAsLong();

        station.listen(Rig.SPEAKER).orElseThrow();
        third.awaitParked();

        // Half a second is waited before the third connection, and 4 s for its audio.
        long ended = began + Duration.ofMillis(4_500).toNanos();
        assertThat(rig.stations.takeCuts()).isEqualTo(new RelayCuts.Taken(List.of(
            new Cut(1L, 1, began, OptionalLong.of(ended), true, Set.of(Rig.SPEAKER))), Map.of()));
        assertThat(rig.stations.openCuts()).isEmpty();
    }

    @Test
    void audioThatCannotBeMatchedEndsItAsNotJoined() {
        rig.upstream.connection().chunks(BEFORE, PART).end();
        ScriptedUpstream.Connection second = rig.upstream.connection()
            .data(Frames.audio(Codec.AAC, 9, 250))
            .data(Frames.audio(Codec.AAC, 8, 20), Duration.ofSeconds(3));
        Station station = playing();

        station.listen(Rig.SPEAKER).orElseThrow();
        second.awaitParked();

        assertThat(rig.stations.takeCuts().cuts()).singleElement().satisfies(cut -> {
            assertThat(cut.joined()).isFalse();
            assertThat(cut.endedAt()).isPresent();
        });
    }

    @Test
    void anEarlierConnectionThatCouldNotBeMatchedDoesNotCountAgainstALaterOneThatIs() {
        rig.upstream.connection().chunks(BEFORE, PART).end();
        rig.upstream.connection().data(new byte[Connection.JOIN_BYTES]).data(AUDIO);
        ScriptedUpstream.Connection third = rig.upstream.connection().chunks(ON, PART);
        Station station = playing();

        station.listen(Rig.SPEAKER).orElseThrow();
        third.awaitParked();

        assertThat(rig.stations.takeCuts().cuts()).singleElement()
            .satisfies(cut -> assertThat(cut.joined()).isTrue());
    }

    @Test
    void aListenerThatDropsAndComesBackDuringTheCutDoesNotEndIt() {
        ScriptedUpstream.Gate during = new ScriptedUpstream.Gate();
        rig.upstream.connection().chunks(BEFORE, PART).end();
        ScriptedUpstream.Connection second = rig.upstream.connection().openingAt(during)
            .data(ON, Duration.ofSeconds(1));
        Station station = playing();
        long began = rig.ticker.getAsLong();
        Listener first = station.listen(Rig.SPEAKER).orElseThrow();
        during.awaitReached();

        rig.ticker.advance(Duration.ofSeconds(8));
        first.close();
        rig.ticker.advance(Duration.ofSeconds(1));
        station.listen(OTHER).orElseThrow();
        during.release();
        second.awaitParked();

        assertThat(rig.stations.takeCuts().cuts()).containsExactly(new Cut(1L, 1, began,
            OptionalLong.of(began + Duration.ofSeconds(10).toNanos()), true,
            Set.of(Rig.SPEAKER, OTHER)));
    }

    @Test
    void aStationThatStopsDuringACutGivesItWithNoEnd() {
        ScriptedUpstream.Gate during = new ScriptedUpstream.Gate();
        rig.upstream.connection().chunks(BEFORE, PART).end();
        rig.upstream.connection().openingAt(during);
        Station station = playing();
        long began = rig.ticker.getAsLong();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        during.awaitReached();

        listener.close();
        rig.ticker.advance(Station.LINGER);
        during.release();

        assertThat(taken(1)).containsExactly(
            new Cut(1L, 1, began, OptionalLong.empty(), true, Set.of(Rig.SPEAKER)));
        assertThat(rig.stations.openCuts()).isEmpty();
    }

    @Test
    void theNextCutOfAStationHasTheNextNumber() {
        int again = 150 * FRAME;
        rig.upstream.connection().chunks(BEFORE, PART).end();
        rig.upstream.connection().chunks(Frames.slice(AUDIO, CUT - REPLAY, again), PART).end();
        ScriptedUpstream.Connection third = rig.upstream.connection()
            .chunks(Frames.slice(AUDIO, again - REPLAY, AUDIO.length), PART);
        Station station = playing();

        station.listen(Rig.SPEAKER).orElseThrow();
        third.awaitParked();

        assertThat(rig.stations.takeCuts().cuts()).extracting(Cut::number).containsExactly(1L, 2L);
        assertThat(rig.stations.takeCuts().cuts()).isEmpty();
    }

    @Test
    void anObjectMadeAgainForAStationGivesItsCutsTheSameStationAndNumbersOfTheirOwn() {
        List<Cut> open = new ArrayList<>();
        for (int made = 0; made < 2; made++) {
            ScriptedUpstream.Gate again = new ScriptedUpstream.Gate();
            rig.upstream.connection().chunks(BEFORE, PART).end();
            rig.upstream.connection().openingAt(again);
            Station station = playing();
            station.identified("the station");
            station.listen(Rig.SPEAKER).orElseThrow();
            again.awaitReached();
            open.addAll(rig.stations.openCuts());
            again.release();
            station.close();
        }

        assertThat(open).extracting(Cut::station).containsExactly("the station", "the station");
        assertThat(open).extracting(Cut::number).containsExactly(1L, 2L);
    }

    @Test
    void connectingForTheFirstTimeIsNoCutHoweverManyTriesItTakes() {
        rig.upstream.connection().refused();
        rig.upstream.connection().silence();
        ScriptedUpstream.Connection third = rig.upstream.connection().chunks(BEFORE, PART);
        Station station = playing();

        station.listen(Rig.SPEAKER).orElseThrow();
        third.awaitParked();

        assertNoCut();
    }

    @Test
    void aConnectionThatEndsWithNobodyListeningIsNoCut() {
        rig.upstream.connection().chunks(BEFORE, PART).end();
        ScriptedUpstream.Connection second = rig.upstream.connection();
        Station station = playing();

        station.awaitAudio(rig.soon());
        second.awaitParked();

        assertNoCut();
    }

    @Test
    void aQuietSpellWithinThePatienceIsNoCut() {
        ScriptedUpstream.Connection first = rig.upstream.connection().chunks(BEFORE, PART)
            .after(Duration.ofSeconds(2), Frames.slice(AUDIO, CUT, CUT + PART));
        Station station = playing();

        station.listen(Rig.SPEAKER).orElseThrow();
        first.awaitParked();

        assertNoCut();
    }

    @Test
    void aStationFoundUnsuitableIsNoCut() {
        rig.upstream.connection().data(new byte[Pace.FRAMELESS_MOST + 1]).then((connection, into, timeout) -> {
            throw new SocketTimeoutException("silent");
        });
        Station station = rig.station();

        station.listen(Rig.SPEAKER).orElseThrow();
        rig.awaitStopped(station);

        assertNoCut();
    }

    @Test
    void closingTheRelayIsNoCutAndNothingOfOneIsReadAfter() {
        rig.upstream.connection().chunks(BEFORE, PART).end();
        ScriptedUpstream.Connection second = rig.upstream.connection().chunks(OLD, PART);
        Station station = playing();
        station.listen(Rig.SPEAKER).orElseThrow();
        second.awaitParked();
        assertThat(rig.stations.openCuts()).hasSize(1);

        rig.stations.close();

        assertNoCut();
    }

    @Test
    void closingAStationThatPlaysIsNoCut() {
        ScriptedUpstream.Connection connection = rig.upstream.connection().chunks(BEFORE, PART);
        Station station = playing();
        station.listen(Rig.SPEAKER).orElseThrow();
        connection.awaitParked();

        station.close();

        assertNoCut();
    }

    @Test
    void aCutIsToldWhenTheStationsThreadDies() {
        rig.upstream.connection().chunks(BEFORE, PART).end();
        rig.upstream.connection().then((connection, into, timeout) -> {
            throw new AssertionError("the thread dies, as this test means it to");
        });
        Station station = playing();
        long began = rig.ticker.getAsLong();

        station.listen(Rig.SPEAKER).orElseThrow();

        assertThat(taken(1)).containsExactly(
            new Cut(1L, 1, began, OptionalLong.empty(), true, Set.of(Rig.SPEAKER)));
        assertThat(rig.stations.openCuts()).isEmpty();
    }

    @Test
    void aSecondCutNamesOnlyThoseListeningToItAndLeavesTheFirstAsItWas() {
        ScriptedUpstream.Gate between = new ScriptedUpstream.Gate();
        ScriptedUpstream.Gate during = new ScriptedUpstream.Gate();
        rig.upstream.connection().chunks(BEFORE, PART).end();
        rig.upstream.connection().chunks(ON, PART).gate(between).end();
        rig.upstream.connection().openingAt(during);
        Station station = playing();
        Listener first = station.listen(Rig.SPEAKER).orElseThrow();
        between.awaitReached();
        List<Cut> healed = rig.stations.takeCuts().cuts();

        station.listen(OTHER).orElseThrow();
        first.close();
        between.release();
        during.awaitReached();

        assertThat(rig.stations.openCuts()).extracting(Cut::speakers).containsExactly(Set.of(OTHER));
        assertThat(healed).extracting(Cut::speakers).containsExactly(Set.of(Rig.SPEAKER));
        during.release();
    }

    /** A station that has played and is then found to send far faster than it plays. */
    @Test
    void aStationFoundUnsuitableAfterItHasPlayedIsNoCut() {
        rig.upstream.connection().data(Frames.audio(Codec.AAC, 1, 2_000));
        Station station = rig.station();

        station.listen(Rig.SPEAKER).orElseThrow();
        rig.awaitStopped(station);
        station.close();

        assertThat(station.verdict()).isEqualTo(Verdict.UNSUITABLE);
        assertNoCut();
    }

    @Test
    void aFullQueueCountsAgainstEachStationWhatItDoesNotKeepOfIt() {
        for (int number = 1; number <= Stations.CUTS_MOST; number++) {
            rig.stations.offer(new Cut("one", number, number, OptionalLong.of(1), true, Set.of()));
        }
        rig.stations.offer(new Cut("one", 33, 40, OptionalLong.of(41), true, Set.of()));
        rig.stations.offer(new Cut("other", 34, 50, OptionalLong.of(51), true, Set.of()));
        rig.stations.offer(new Cut("one", 35, 60, OptionalLong.of(61), true, Set.of()));

        RelayCuts.Taken taken = rig.stations.takeCuts();

        assertThat(taken.cuts()).hasSize(Stations.CUTS_MOST).extracting(Cut::number).startsWith(1L, 2L);
        assertThat(taken.dropped()).containsExactlyInAnyOrderEntriesOf(Map.of(
            "one", new RelayCuts.Dropped(2, 40, 60), "other", new RelayCuts.Dropped(1, 50, 50)));
        assertThat(rig.stations.takeCuts()).isEqualTo(new RelayCuts.Taken(List.of(), Map.of()));
    }

    @Test
    void aCutSaysHowManyListenedAndNotFromWhere() {
        Cut cut = new Cut("global_svc_1", 2, 0, OptionalLong.empty(), true, Set.of(OTHER));

        assertThat(cut).hasToString("Cut[number=2, speakers=1]");
    }

    private List<Cut> taken(int count) {
        List<Cut> all = new ArrayList<>();
        AtomicInteger seen = new AtomicInteger();
        Eventually.await("the cuts to be offered", () -> {
            all.addAll(rig.stations.takeCuts().cuts());
            seen.set(all.size());
            return seen.get() >= count;
        });
        return all;
    }

    private void assertNoCut() {
        assertThat(rig.stations.openCuts()).isEmpty();
        assertThat(rig.stations.takeCuts().cuts()).isEmpty();
    }
}
