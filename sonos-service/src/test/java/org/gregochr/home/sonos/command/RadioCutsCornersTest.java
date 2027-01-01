package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import java.util.OptionalLong;
import java.util.Set;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Cut;
import org.gregochr.home.sonos.relay.RelayCuts;
import org.junit.jupiter.api.Test;

/** The corners of what is kept, moved and waited for when cuts and stations meet. */
class RadioCutsCornersTest extends RadioCutsBench {

    /** Forgetting what was dropped must not forget a cut still open: it keeps the rooms it began with. */
    @Test
    void droppedCutsTakeNothingFromACutStillOpenOnTheirStationOrAnother() {
        playing(FIRST, SECOND);
        opens(cut(1, 1, 5, LOUNGE));
        opens(cut(1, 2, 6, LOUNGE));
        opens(cut(2, 1, 7, KITCHEN));
        at(8);
        open.removeFirst();
        dropped.put(1L, new RelayCuts.Dropped(1, tickAt(5), tickAt(5)));
        groups.clear();
        at(9);
        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::count).isEqualTo(1);

        ends(cut(1, 2, 6, LOUNGE), 70, true);
        ends(cut(2, 1, 7, KITCHEN), 70, true);
        at(75);

        assertThat(cuts).extracting(RadioCuts.Occurrence::rooms)
            .containsExactlyInAnyOrder(List.of(), List.of("lounge", "study"), List.of("kitchen"));
    }

    @Test
    void aCutNoSpeakerWasSeenOnCannotBeSaidToBeHidden() {
        ends(cut(1, 1, 10), 12, true);

        at(17);

        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::hidden).isNull();
    }

    /** One station's occurrence goes: another's open cut stays in its own, under its own id. */
    @Test
    void sendingOneStationsOccurrenceLeavesAnotherStationsOpenCutItsId() {
        playing(FIRST, SECOND);
        ends(cut(1, 1, 10, LOUNGE), 12, true);
        opens(cut(2, 1, 11, KITCHEN));
        at(17);
        ends(cut(2, 1, 11, KITCHEN), 20, true);

        at(25);

        assertThat(cuts).extracting(RadioCuts.Occurrence::cutId, RadioCuts.Occurrence::rooms)
            .containsExactly(tuple("id-2", List.of("lounge", "study")), tuple("id-1", List.of("kitchen")));
    }

    @Test
    void anotherStationsSettlingCutDoesNotHoldBackAStationsDroppedOnes() {
        ends(cut(2, 1, 10, KITCHEN), 12, true);
        dropped.put(1L, new RelayCuts.Dropped(2, tickAt(10), tickAt(11)));

        at(13);

        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::count).isEqualTo(2);
    }
    /** A drop takes its own station's cuts that are no longer open, and nothing else. */
    @Test
    void aDropTakesOnlyItsStationsCutsThatAreNoLongerOpen() {
        Cut kept = cut(1, 1, 1, LOUNGE);
        Cut lost = cut(1, 2, 2, LOUNGE);
        Cut unlisted = cut(2, 1, 3, KITCHEN);
        opens(kept);
        opens(lost);
        opens(unlisted);
        at(4);
        assertThat(radio.held()).isEqualTo(5);
        open.remove(lost);
        open.remove(unlisted);
        dropped.put(1L, new RelayCuts.Dropped(1, tickAt(2), tickAt(2)));

        at(5);

        // Two stations' lines, and the cuts other than the one lost.
        assertThat(radio.held()).isEqualTo(4);
    }

    /** A cut that ended with no new audio and was not joined is not thereby one that was heard. */
    @Test
    void anEndWithNoTimeSaysNothingOfWhetherTheCutWasHeard() {
        playing(FIRST);
        at(1);
        ended.add(new Cut(1L, 101, tickAt(1), OptionalLong.empty(), false, Set.of(LOUNGE)));
        at(2);

        at(7);

        assertThat(cuts).singleElement().extracting(RadioCuts.Occurrence::hidden).isNull();
    }

    @Test
    void aGroupsStopIsLetGoOnceItsCutsAreThoughAnotherGroupsCutIsStillHeld() {
        playing(FIRST, SECOND);
        at(1);
        Cut first = cut(1, 1, 2, LOUNGE);
        opens(first);
        at(3);
        evidence.transport(FIRST, TransportState.STOPPED);
        at(4);
        assertThat(stopped).isNotEmpty();
        ends(first, 5, true);
        opens(cut(2, 1, 5, KITCHEN));
        at(10);

        at(100);

        // The other station's line and its cut.
        assertThat(radio.held()).isEqualTo(2);
    }
}
