package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;

import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/** A call that may still land: what is a landing, and whose it is. */
class RoomLandingsTest {

    private static final String ROOM = "1";

    private static Told told(long seq, long second, RoomEvent what) {
        return new Told(new Mark(seq, seconds(second)), seq, ROOM, what);
    }

    private static Memory tell(Memory memory, Told told, long now) {
        return memory.tell(told, seconds(now));
    }

    /** Whether a load's time-out leaves it to land as a stop at its address, told what the room said around it. */
    private static boolean lands(Doing before, Doing between) {
        Room room = room().at(0, report(RELAY, before)).at(1, load(RoomEvent.By.PRESS, RELAY, false))
            .answered(2, Delivery.UNSURE, false);
        if (between != null) {
            room.at(33, report(RELAY, between));
        }
        room.at(34, report(RELAY, Doing.STOPPED));
        return room.facts().unanswered().isEmpty();
    }

    @Test
    void standingStoppedWhereItStoodWhenTheLoadWentOutIsNoLanding() {
        assertThat(lands(Doing.STOPPED, null)).isFalse();
        assertThat(lands(Doing.STOPPED, Doing.TRANSITIONING)).isTrue();
        assertThat(lands(Doing.PLAYING, null)).isTrue();
    }

    @Test
    void stoppedAtAnotherAddressWhenTheLoadWentOutIsNoStandingThere() {
        Room room = room().at(0, report(DIRECT, Doing.STOPPED)).at(1, load(RoomEvent.By.PRESS, RELAY, false))
            .answered(2, Delivery.UNSURE, false).at(34, report(RELAY, Doing.STOPPED));

        assertThat(room.facts().unanswered()).isEmpty();
    }

    @Test
    void aStopWhereACallIsUnansweredIsItsLandingOnceOnly() {
        Room room = room().at(0, report(RELAY, Doing.PLAYING)).at(1, load(RoomEvent.By.PRESS, RELAY, true))
            .answered(2, Delivery.UNSURE, false).at(33, report(RELAY, Doing.STOPPED));
        assertThat(room.facts().unanswered()).isEmpty();
        assertThat(room.facts().last()).isNotEqualTo(Last.SILENCE);

        room.at(34, report(RELAY, Doing.TRANSITIONING)).at(35, report(RELAY, Doing.STOPPED));

        assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void whatAJoinerWaitsForAndWhatItsSpeakerHoldsStayItsOwn() {
        RoomFacts own = room().at(0, report(ALBUM, Doing.PAUSED)).at(1, new RoomEvent.Waiting(true))
            .at(2, new RoomEvent.Judging(true)).at(3, offline(Doing.PAUSED)).facts();
        RoomFacts group = room().at(0, report(RELAY, Doing.PLAYING)).at(1, new RoomEvent.Waiting(true))
            .at(1, new RoomEvent.Waiting(true)).pressed(4, false).facts();

        RoomFacts joined = own.joining("1", group, new Mark(99, seconds(10)));

        assertThat(joined)
            .extracting(RoomFacts::waiting, RoomFacts::judging, RoomFacts::awaitingWord, RoomFacts::wordAt,
                RoomFacts::address, RoomFacts::pauseExplains, RoomFacts::playExplains, RoomFacts::pausedSince,
                RoomFacts::followsSince, RoomFacts::missed)
            .containsExactly(own.waiting(), own.judging(), own.awaitingWord(), own.wordAt(), own.address(),
                own.pauseExplains(), own.playExplains(), own.pausedSince(), own.followsSince(), own.missed());
        assertThat(joined.last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aRestoresOwnLandingIsNoSignOfLife() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, told(2, 2, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT, Loaded.DIRECT,
            RELAY, false, RoomFacts.NEVER, seconds(2))), 2);
        memory = tell(memory, told(3, 3, new RoomEvent.Answered(2, Restore.Delivery.UNSURE, false)), 3);
        memory = tell(memory, told(4, 34, report(DIRECT, Doing.STOPPED)), 34);

        assertThat(memory.of(ROOM).owed().delivery()).isEqualTo(Restore.Delivery.ANSWERED);
        assertThat(memory.of(ROOM).aliveAt()).isEqualTo(RoomFacts.NEVER);
    }

    @Test
    void aJoinersOwnLoadThatLandsIntoAGroupThatNeverLoadedOwesWhatWasSent() {
        Memory memory = tell(Memory.empty(), new Told(new Mark(1, seconds(1)), 1, "2",
            load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, new Told(new Mark(2, seconds(2)), 1, "2",
            new RoomEvent.Answered(1, Restore.Delivery.UNSURE, false)), 2);
        memory = tell(memory, new Told(new Mark(3, seconds(3)), 3, "2", new RoomEvent.Joined(ROOM)), 3);
        memory = tell(memory, new Told(new Mark(4, seconds(34)), 4, "2", report(RELAY, Doing.STOPPED)), 34);

        assertThat(memory.of("2").owed().key()).isEqualTo(KEY);
    }
}
