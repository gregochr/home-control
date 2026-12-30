package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.look;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;

import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/**
 * Section 26.1: a sound counts for a debt only if it is later than the press that made it. The old station heard in the
 * very second of the press is not that press's music, so its failure replaces nothing (main 1143).
 */
class SameSecondSoundTest {

    /** The old station sounds at this second, another is pressed at 3 s, and the room is lost before an answer. */
    private static Room pressedSecondAfterSoundAt(long second) {
        Room room = room().at(second, report(DIRECT, Doing.PLAYING)).at(second, report(RELAY, Doing.PLAYING))
            .at(3, new RoomEvent.Press(true, false, false));
        room.at(3, new RoomEvent.LoadSent(RoomEvent.By.PRESS, "second", "second-own", Loaded.DIRECT, RELAY, true,
            seconds(3)));
        return room.at(3, offline(Doing.PLAYING)).at(4, look(Observation.none()))
            .answered(4, Delivery.UNSURE, false).at(30, look(Observation.none()))
            .at(73, report(RELAY, Doing.TRANSITIONING))
            .at(74, new RoomEvent.Judged(Restore.Cause.STATION_FAILED, seconds(74), KEY, RELAY, Loaded.RELAY,
                RoomFacts.NEVER));
    }

    @Test
    void theOldStationHeardInTheSecondOfThePressIsNoSoundSinceIt() {
        assertThat(pressedSecondAfterSoundAt(3).owed().key()).isEqualTo("second");
    }

    @Test
    void norOneHeardBeforeIt() {
        assertThat(pressedSecondAfterSoundAt(2).owed().key()).isEqualTo("second");
    }
}
