package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.look;
import static org.gregochr.home.sonos.command.Rooms.plainPlay;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;

import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/**
 * Section 25.2: a read that fails after a press of ours that got no answer counts as a spell out of reach that nobody
 * else noticed. So a room found PAUSED on our address afterwards is in a state, and it was not a person's change.
 */
class FailedReadSpellTest {

    /** A favourite pressed at 0 and loaded on the station's own address over an album, its call ended like this. */
    private static Room pressed(Delivery how) {
        return room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, DIRECT, false)).answered(1, how, false);
    }

    private static Last pausedAfterAFailedRead(Room room) {
        return room.at(10, look(Observation.none())).at(40, report(DIRECT, Doing.PAUSED)).facts().last();
    }

    @Test
    void afterAPressWithNoAnswerThePauseThenFoundIsAState() {
        assertThat(pausedAfterAFailedRead(pressed(Delivery.UNSURE))).isEqualTo(Last.MUSIC);
    }

    @Test
    void afterAPlainPlayWithNoAnswerToo() {
        // A plain play makes a debt of its own on the relay's address.
        Room room = room().pressed(0, true).at(0, plainPlay(RELAY)).answered(1, Delivery.UNSURE, false);

        assertThat(room.at(10, look(Observation.none())).at(40, report(RELAY, Doing.PAUSED)).facts().last())
            .isEqualTo(Last.MUSIC);
    }

    @Test
    void afterAnAnsweredPressItIsNoSpell() {
        assertThat(pausedAfterAFailedRead(pressed(Delivery.ANSWERED))).isEqualTo(Last.SILENCE);
    }

    @Test
    void norWhereOnlyARestoreGotNoAnswer() {
        Room room = pressed(Delivery.ANSWERED).at(2, load(RoomEvent.By.RESTORE, DIRECT, false))
            .answered(3, Delivery.UNSURE, false);

        assertThat(pausedAfterAFailedRead(room)).isEqualTo(Last.SILENCE);
    }

    @Test
    void norWhereTheRoomWasSeenMovingSinceThePress() {
        Room room = pressed(Delivery.UNSURE).at(5, read(DIRECT, Doing.TRANSITIONING));

        assertThat(pausedAfterAFailedRead(room)).isEqualTo(Last.SILENCE);
    }

    @Test
    void aReadThatIsAnsweredIsNoSpell() {
        Room room = pressed(Delivery.UNSURE).at(10, read(DIRECT, Doing.STOPPED))
            .at(40, report(DIRECT, Doing.PAUSED));

        assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
    }

    /** Main 924: found paused on what the load was to replace, which played, after a spell only the read noticed. */
    private static Room overTheStation() {
        return room().pressed(0, true).at(0, new RoomEvent.LoadSent(RoomEvent.By.PRESS, Rooms.KEY, RELAY,
            Restore.Loaded.RELAY, DIRECT, true, 0)).answered(1, Delivery.UNSURE, false);
    }

    private static Restore.Decision decided(Room room) {
        return room.at(40, report(DIRECT, Doing.PAUSED)).at(41, read(DIRECT, Doing.PAUSED))
            .decide(42, Rooms.seen(DIRECT, Doing.PAUSED), Rooms.nobody());
    }

    @Test
    void afterAFailedReadAPauseOfWhatWasToBeReplacedIsNotAPersons() {
        Room room = overTheStation().at(10, look(Observation.none()));

        assertThat(decided(room)).isNotInstanceOf(Restore.Leave.class);
    }

    /** A spell before the load was sent says nothing of what that load was to replace. */
    @Test
    void norIsItAfterASpellThatCameBeforeTheLoad() {
        Room room = room().at(0, Rooms.offline(Doing.STOPPED)).at(10, report(RELAY, Doing.STOPPED))
            .pressed(20, true).at(20, new RoomEvent.LoadSent(RoomEvent.By.PRESS, Rooms.KEY, RELAY,
                Restore.Loaded.RELAY, DIRECT, true, seconds(20))).answered(21, Delivery.UNSURE, false);

        assertThat(decided(room)).isInstanceOf(Restore.Leave.class);
    }

    /** The control: with every read answered it is a person's. */
    @Test
    void withNoFailedReadItIsAPersons() {
        assertThat(decided(overTheStation())).isInstanceOf(Restore.Leave.class);
    }
}
