package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/** Evening BP1: a deck pause is never undone, so it stands over a room that comes back playing by itself. */
class DeckPauseStandsTest {

    @Test
    void aDeckPauseOfARoomStoppedAtTheSpeakerStandsThroughTwoDropouts() {
        Room room = room().at(0, report(RELAY, Doing.PLAYING)).at(10, report(RELAY, Doing.STOPPED))
            .pressed(20, false).at(25, read(RELAY, Doing.STOPPED))
            .at(60, offline(Doing.STOPPED)).at(120, report(RELAY, Doing.PLAYING));

        assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
        assertThat(room.owed()).isNull();

        room.at(180, offline(Doing.PLAYING)).at(240, report(RELAY, Doing.PLAYING));

        assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
        assertThat(room.owed()).isNull();
    }
}
