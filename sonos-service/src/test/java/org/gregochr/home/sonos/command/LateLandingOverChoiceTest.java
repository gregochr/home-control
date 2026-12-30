package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.OTHER;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.room;

import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/**
 * Section 26.4: somebody chose other music, and a timed-out call of ours then landed over it. The later choice stands:
 * nothing of ours is sent after it (main 1691).
 */
class LateLandingOverChoiceTest {

    /** A favourite pressed and loaded, the call without an answer, so that it may still land. */
    private static Room unsure() {
        return room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, DIRECT, false))
            .answered(3, Delivery.UNSURE, false);
    }

    @Test
    void theLandingOverLaterChosenMusicOwesNothingAndIsNobodysStop() {
        Room landed = unsure().at(6, read(OTHER, Doing.PLAYING)).left(6, Restore.Why.CHOSEN_ELSE, 6)
            .at(8, read(DIRECT, Doing.STOPPED));

        assertThat(landed.owed()).isNull();
        assertThat(landed.facts().last()).isNotEqualTo(Last.SILENCE);
        assertThat(landed.at(40, read(DIRECT, Doing.STOPPED)).owed()).isNull();
    }

    @Test
    void soItDoesWhereWhatWasChosenWasStillOpening() {
        Room landed = unsure().at(6, read(OTHER, Doing.TRANSITIONING)).left(6, Restore.Why.CHOSEN_ELSE, 6)
            .at(8, read(DIRECT, Doing.STOPPED));

        assertThat(landed.owed()).isNull();
    }

    @Test
    void withNothingChosenTheLandingIsOurLoad() {
        Room landed = unsure().at(8, read(DIRECT, Doing.STOPPED));

        assertThat(landed.owed()).isNotNull();
        assertThat(landed.owed().delivery()).isEqualTo(Delivery.ANSWERED);
    }

    /** A room that only stands on something else has had no music chosen for it: the landing still counts. */
    @Test
    void aDebtLeftForARoomStandingElsewhereKeepsItsLanding() {
        Room landed = unsure().at(6, read(OTHER, Doing.STOPPED)).left(6, Restore.Why.CHOSEN_ELSE, 6)
            .at(8, read(DIRECT, Doing.STOPPED));

        assertThat(landed.owed()).isNotNull();
    }

    /** Nor does a debt that ended for another reason take the landing from it. */
    @Test
    void aDebtThatEndedPaidKeepsItsLanding() {
        Room landed = unsure().at(6, read(OTHER, Doing.PLAYING)).left(6, Restore.Why.EXPIRED, 6)
            .at(8, read(DIRECT, Doing.STOPPED));

        assertThat(landed.owed()).isNotNull();
    }
}
