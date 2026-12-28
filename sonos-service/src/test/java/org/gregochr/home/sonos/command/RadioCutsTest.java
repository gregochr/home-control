package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Cut;
import org.gregochr.home.sonos.relay.RelayCuts;
import org.gregochr.home.sonos.room.ItemValue;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What is told of the radio's cuts, and when (docs/STEP-13.md section 6). */
class RadioCutsTest {

    private static final Instant BEGAN = Instant.parse("2026-12-28T12:00:00Z");
    private static final InetAddress LOUNGE = address(1);
    private static final InetAddress KITCHEN = address(2);
    private static final InetAddress STRANGER = address(9);
    private static final PlayerId FIRST = new PlayerId("RINCON_00000000000101400");
    private static final PlayerId SECOND = new PlayerId("RINCON_00000000000201400");
    private static final ItemValue ITEM = new ItemValue("global-player", "station", "heart");
    private static final RadioCuts.Group LOUNGE_GROUP =
        new RadioCuts.Group(FIRST, List.of("lounge", "study"), ITEM, "heart");
    private static final RadioCuts.Group KITCHEN_GROUP =
        new RadioCuts.Group(SECOND, List.of("kitchen"), null, null);

    private final ManualTicker ticker = new ManualTicker();
    private final RadioEvidence evidence = new RadioEvidence(ticker);
    private final List<Cut> open = new ArrayList<>();
    private final List<Cut> ended = new ArrayList<>();
    private final Map<Object, RelayCuts.Dropped> dropped = new HashMap<>();
    private final Map<InetAddress, RadioCuts.Group> groups =
        new HashMap<>(Map.of(LOUNGE, LOUNGE_GROUP, KITCHEN, KITCHEN_GROUP));
    private final List<RadioCuts.Occurrence> cuts = new ArrayList<>();
    private final List<RadioCuts.Stopped> stopped = new ArrayList<>();
    private final List<RadioCuts.Totals> totals = new ArrayList<>();
    private int ids;
    private final long start = ticker.getAsLong();
    private final RadioCuts radio = new RadioCuts(source(), speaker -> Optional.ofNullable(groups.get(speaker)),
        tell(), evidence, ticker, () -> BEGAN.plusNanos(ticker.getAsLong() - start), () -> "id-" + ++ids);

    private static InetAddress address(int last) {
        try {
            return InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, (byte) last});
        } catch (UnknownHostException e) {
            throw new AssertionError(e);
        }
    }

    private RelayCuts source() {
        return new RelayCuts() {
            @Override
            public List<Cut> openCuts() {
                return List.copyOf(open);
            }

            @Override
            public Taken takeCuts() {
                Taken taken = new Taken(ended, dropped);
                ended.clear();
                dropped.clear();
                return taken;
            }
        };
    }

    private RadioCuts.Tell tell() {
        return new RadioCuts.Tell() {
            @Override
            public void cut(RadioCuts.Occurrence occurrence) {
                cuts.add(occurrence);
            }

            @Override
            public void stopped(RadioCuts.Stopped word) {
                stopped.add(word);
            }

            @Override
            public void totals(RadioCuts.Totals now) {
                totals.add(now);
            }
        };
    }

    /** Moves to a number of seconds after the start and ticks. */
    private void at(double seconds) {
        ticker.advance(Duration.ofNanos(tickAt(seconds) - ticker.getAsLong()));
        radio.tick();
    }

    private long tickAt(double seconds) {
        return start + Duration.ofMillis((long) (seconds * 1_000)).toNanos();
    }

    private Cut cut(long station, long number, double from, InetAddress... speakers) {
        // A cut's number is its own among all stations.
        return new Cut(station, station * 100 + number, tickAt(from), OptionalLong.empty(), true, Set.of(speakers));
    }

    private void opens(Cut cut) {
        open.add(cut);
    }

    private void ends(Cut cut, double when, boolean joined) {
        open.removeIf(one -> one.number() == cut.number());
        ended.add(new Cut(cut.station(), cut.number(), cut.startedAt(), OptionalLong.of(tickAt(when)), joined,
            cut.speakers()));
    }

    private void playing(PlayerId... players) {
        for (PlayerId player : players) {
            evidence.transport(player, TransportState.PLAYING);
        }
    }

    @Test
    void aCutNoRoomHeardIsToldOnceTheSpeakersHaveHadTheirSay() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE), 12.5, true);
        at(17);
        assertThat(cuts).isEmpty();
        assertThat(totals).isEmpty();

        at(17.5);
        at(18);

        assertThat(cuts).containsExactly(new RadioCuts.Occurrence("radio-cut", "id-1", List.of("lounge", "study"),
            true, 1, BEGAN.plusSeconds(10), 2_500L, ITEM, "heart"));
        assertThat(totals).containsExactly(new RadioCuts.Totals(1, BEGAN.plusSeconds(10)));
        assertThat(stopped).isEmpty();
    }

    @Test
    void aRoomThatRebuffersEvenAsTheAudioReturnsHeardIt() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE), 30, true);
        at(32);
        evidence.transport(FIRST, TransportState.TRANSITIONING);

        at(35);

        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::hidden).isEqualTo(false);
    }

    @Test
    void audioThatWasSkippedWasHeard() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE), 12, false);

        at(17);

        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::hidden).isEqualTo(false);
    }

    @Test
    void aStationThatStopsWithNoAudioBackSaysNeitherHowLongNorWhetherItWasHidden() {
        playing(FIRST);
        opens(cut(1, 1, 10, LOUNGE));
        at(20);
        Cut over = open.removeFirst();
        ended.add(over);

        at(80);
        at(85);

        assertThat(cuts).singleElement().satisfies(told -> {
            assertThat(told.hidden()).isNull();
            assertThat(told.durationMs()).isNull();
            assertThat(told.count()).isEqualTo(1);
        });
    }

    @Test
    void aSpeakerThatIsNobodysSaysNothingUnlessAnotherRoomHeardIt() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE, STRANGER), 12, true);
        at(17);
        assertThat(cuts.getLast().hidden()).isNull();

        ends(cut(2, 1, 20, LOUNGE, STRANGER), 30, true);
        ticker.advance(Duration.ofSeconds(8));
        evidence.transport(FIRST, TransportState.STOPPED);
        at(35);

        assertThat(cuts.getLast().hidden()).isFalse();
    }

    @Test
    void oneGroupThatCannotBeToldLeavesItUnknownAndOneThatHeardItDoesNot() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE, KITCHEN), 12, true);
        at(17);
        assertThat(cuts.getLast().hidden()).isNull();

        playing(SECOND);
        ends(cut(2, 1, 20, LOUNGE, KITCHEN), 40, true);
        ticker.advance(Duration.ofSeconds(10));
        evidence.transport(SECOND, TransportState.TRANSITIONING);
        at(45);

        assertThat(cuts.getLast().hidden()).isFalse();
        assertThat(cuts.getLast().rooms()).containsExactly("kitchen", "lounge", "study");
    }

    @Test
    void aRoomThatJoinsDuringTheCutIsAmongItsRooms() {
        playing(FIRST, SECOND);
        opens(cut(1, 1, 10, LOUNGE));
        at(12);
        open.clear();
        ends(cut(1, 1, 10, LOUNGE, KITCHEN), 14, true);

        at(19);

        assertThat(cuts).singleElement().satisfies(told -> {
            assertThat(told.rooms()).containsExactly("kitchen", "lounge", "study");
            assertThat(told.hidden()).isTrue();
        });
    }

    @Test
    void aStationTellsOfItsCutsOnceAMinute() {
        playing(FIRST);
        ends(cut(1, 1, 0, LOUNGE), 1, true);
        at(6);
        ends(cut(1, 2, 10, LOUNGE), 12, true);
        at(17);
        ends(cut(1, 3, 57, LOUNGE), 60, true);
        at(65);
        assertThat(cuts).hasSize(1);
        assertThat(totals).hasSize(1);

        at(65.9);
        assertThat(cuts).hasSize(1);
        at(66);

        assertThat(cuts).hasSize(2);
        assertThat(cuts.getLast()).isEqualTo(new RadioCuts.Occurrence("radio-cut", "id-2",
            List.of("lounge", "study"), true, 2, BEGAN.plusSeconds(10), 5_000L, ITEM, "heart"));
        assertThat(totals).containsExactly(new RadioCuts.Totals(1, BEGAN),
            new RadioCuts.Totals(3, BEGAN.plusSeconds(57)));
    }

    @Test
    void oneCutHeardMakesTheWholeMinutesOccurrenceNotHidden() {
        playing(FIRST);
        ends(cut(1, 1, 0, LOUNGE), 1, true);
        at(6);
        ends(cut(1, 2, 10, LOUNGE), 12, false);
        ends(cut(1, 3, 20, LOUNGE), 22, true);

        at(66);

        assertThat(cuts.getLast().hidden()).isFalse();
    }

    @Test
    void aCutStillOpenAtTheMinutesEndGoesInTheNextOccurrence() {
        playing(FIRST);
        ends(cut(1, 1, 0, LOUNGE), 1, true);
        at(6);
        ends(cut(1, 2, 10, LOUNGE), 12, true);
        opens(cut(1, 3, 50, LOUNGE));
        at(66);
        assertThat(cuts).extracting(RadioCuts.Occurrence::count).containsExactly(1, 1);

        ends(cut(1, 3, 50, LOUNGE), 70, true);
        at(125.9);
        assertThat(cuts).hasSize(2);
        at(126);

        assertThat(cuts).extracting(RadioCuts.Occurrence::cutId).containsExactly("id-1", "id-2", "id-3");
        assertThat(cuts.getLast().startedAt()).isEqualTo(BEGAN.plusSeconds(50));
    }

    @Test
    void aStationMadeAgainWithinItsMinuteStillGivesOneOccurrence() {
        playing(FIRST);
        ends(cut(1, 1, 0, LOUNGE), 1, true);
        at(6);
        // A new object for the same station: its cuts carry the same identity.
        ends(cut(1, 2, 30, LOUNGE), 31, true);
        at(40);

        assertThat(cuts).hasSize(1);
        at(66);

        assertThat(cuts).hasSize(2);
    }

    @Test
    void eachStationHasItsOwnMinute() {
        playing(FIRST, SECOND);
        ends(cut(1, 1, 0, LOUNGE), 1, true);
        ends(cut(2, 1, 0, KITCHEN), 1, true);

        at(6);

        assertThat(cuts).extracting(RadioCuts.Occurrence::cutId).containsExactly("id-1", "id-2");
        assertThat(totals).extracting(RadioCuts.Totals::count).containsExactly(1L, 2L);
    }

    @Test
    void aRoomThatStopsDuringACutIsToldWithTheIdTheOccurrenceWillHave() {
        playing(FIRST);
        opens(cut(1, 1, 10, LOUNGE));
        at(12);
        ticker.advance(Duration.ofSeconds(18));
        evidence.transport(FIRST, TransportState.STOPPED);

        at(31);
        at(32);

        assertThat(stopped).containsExactly(new RadioCuts.Stopped("radio-stopped", "lounge", "id-1"),
            new RadioCuts.Stopped("radio-stopped", "study", "id-1"));
        assertThat(cuts).isEmpty();
        ends(cut(1, 1, 10, LOUNGE), 33, true);
        at(38);
        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::cutId).isEqualTo("id-1");
    }

    @Test
    void aStopWithinThirtySecondsOfTheCutIsToldAndALaterOneIsNot() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE), 12, true);
        at(20);
        ticker.advance(Duration.ofSeconds(22));
        evidence.transport(FIRST, TransportState.STOPPED);
        at(42);
        assertThat(stopped).extracting(RadioCuts.Stopped::cutId).containsExactly("id-1", "id-1");

        stopped.clear();
        playing(FIRST);
        ends(cut(1, 2, 100, LOUNGE), 102, true);
        at(110);
        ticker.advance(Duration.ofSeconds(23));
        evidence.transport(FIRST, TransportState.STOPPED);
        at(134);

        assertThat(stopped).isEmpty();
    }

    @Test
    void aRoomACommandStoppedIsNotTold() {
        playing(FIRST);
        opens(cut(1, 1, 10, LOUNGE));
        at(12);
        evidence.commanded(FIRST);
        evidence.transport(FIRST, TransportState.STOPPED);

        at(13);

        assertThat(stopped).isEmpty();
    }

    @Test
    void whatWasDroppedIsCountedAndThenNothingIsSaidOfHidingOrLength() {
        playing(FIRST);
        opens(cut(1, 1, 5, LOUNGE));
        at(6);
        open.clear();
        ends(cut(1, 2, 10, LOUNGE), 12, false);
        dropped.put(1L, new RelayCuts.Dropped(3, tickAt(5), tickAt(9)));

        at(17);

        assertThat(cuts).singleElement().satisfies(told -> {
            assertThat(told.count()).isEqualTo(4);
            assertThat(told.hidden()).isNull();
            assertThat(told.durationMs()).isNull();
            assertThat(told.startedAt()).isEqualTo(BEGAN.plusSeconds(5));
        });
        assertThat(totals).containsExactly(new RadioCuts.Totals(4, BEGAN.plusSeconds(10)));
        ends(cut(1, 3, 100, LOUNGE), 101, true);
        at(106);
        assertThat(cuts.getLast().count()).isEqualTo(1);
        // The cut that was open and whose end was not kept is forgotten: a much later stop is nothing to do with it.
        ticker.advance(Duration.ofSeconds(100));
        evidence.transport(FIRST, TransportState.STOPPED);
        at(207);
        assertThat(stopped).isEmpty();
    }

    @Test
    void whatWasDroppedIsCountedForItsOwnStation() {
        playing(FIRST, SECOND);
        ends(cut(1, 1, 10, LOUNGE), 12, true);
        dropped.put(2L, new RelayCuts.Dropped(2, tickAt(11), tickAt(13)));

        at(17);

        assertThat(cuts).extracting(RadioCuts.Occurrence::count, RadioCuts.Occurrence::rooms,
                RadioCuts.Occurrence::startedAt)
            .containsExactlyInAnyOrder(tuple(1, List.of("lounge", "study"), BEGAN.plusSeconds(10)),
                tuple(2, List.of(), BEGAN.plusSeconds(11)));
        assertThat(cuts).filteredOn(told -> told.count() == 1).singleElement()
            .extracting(RadioCuts.Occurrence::hidden).isEqualTo(true);
        assertThat(totals.getLast()).isEqualTo(new RadioCuts.Totals(3, BEGAN.plusSeconds(13)));
    }

    @Test
    void anOccurrenceWhoseOnlyCutWasDroppedIsStillSentUnderTheIdAlreadyTold() {
        playing(FIRST);
        opens(cut(1, 1, 10, LOUNGE));
        at(12);
        evidence.transport(FIRST, TransportState.STOPPED);
        at(13);
        assertThat(stopped).extracting(RadioCuts.Stopped::cutId).containsExactly("id-1", "id-1");

        open.clear();
        dropped.put(1L, new RelayCuts.Dropped(1, tickAt(10), tickAt(10)));
        at(14);

        assertThat(cuts).containsExactly(new RadioCuts.Occurrence("radio-cut", "id-1", List.of(), null, 1,
            BEGAN.plusSeconds(10), null, null, null));
        assertThat(totals).containsExactly(new RadioCuts.Totals(1, BEGAN.plusSeconds(10)));
    }

    @Test
    void droppedCutsWaitForTheKeptOnesThatAreStillSettling() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE), 14, true);
        dropped.put(1L, new RelayCuts.Dropped(2, tickAt(11), tickAt(12)));
        at(15);
        assertThat(cuts).isEmpty();

        at(19);

        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::count, RadioCuts.Occurrence::rooms)
            .containsExactly(3, List.of("lounge", "study"));
    }

    @Test
    void aCutStillSettlingDoesNotHoldBackTheOneBeforeItAndGoesInTheNext() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE), 12, true);
        ends(cut(1, 2, 13, LOUNGE), 15, true);

        at(17);
        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::count).isEqualTo(1);

        at(77);
        assertThat(cuts).extracting(RadioCuts.Occurrence::count).containsExactly(1, 1);
    }

    @Test
    void nothingIsHeldOfAStationOrAStopOnceItCanTellNoMore() {
        playing(FIRST);
        ends(cut(1, 1, 10, LOUNGE), 12, true);
        ticker.advance(Duration.ofSeconds(13));
        evidence.transport(FIRST, TransportState.STOPPED);
        at(17);
        assertThat(radio.held()).isEqualTo(3);

        at(42);
        // The cut's time for stops is over; the station's minute is not.
        assertThat(radio.held()).isEqualTo(1);
        at(77);

        assertThat(radio.held()).isZero();
    }

    @Test
    void whatCannotBeToldIsLeftOutOfTheOccurrenceAndNoAddressIsInIt() {
        ends(cut(1, 1, 10, STRANGER), 12, true);
        at(17);

        String json = JsonMapper.builder().build().writeValueAsString(cuts.getFirst());

        assertThat(json).contains("\"name\":\"radio-cut\"", "\"cutId\":\"id-1\"", "\"count\":1",
                "\"startedAt\":\"2026-12-28T12:00:10Z\"", "\"durationMs\":2000", "\"rooms\":[]")
            .doesNotContain("hidden", "item", "favourite", "192.0.2", "RINCON");
    }
}
