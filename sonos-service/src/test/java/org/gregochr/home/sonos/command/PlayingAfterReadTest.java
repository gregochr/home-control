package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.look;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.oldListener;
import static org.gregochr.home.sonos.command.Rooms.plainPlay;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/**
 * Section 24.1: a PLAYING report that names the address of a load of ours, told after a read that found the room at
 * another address, or not playing there, may have been sent before that read or after it. It pays nothing and shows
 * no movement, and a read says.
 */
class PlayingAfterReadTest {

    /** A favourite pressed at 0, loaded on the station's own address over an album, answered. */
    private static Room loaded() {
        return room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, DIRECT, false))
            .answered(1, Delivery.ANSWERED, false);
    }

    /** As {@link #loaded}, then a read at 100 s finds the room like this, and a PLAYING of the load is told. */
    private static Room playingToldAfter(RoomEvent found) {
        return loaded().at(100, found).at(101, report(DIRECT, Doing.PLAYING));
    }

    private static void assertDoubted(Room room, long movedAt) {
        assertThat(room.owed()).isNotNull();
        assertThat(room.facts().heardAt()).isEqualTo(RoomFacts.NEVER);
        assertThat(room.facts().movedAt()).isEqualTo(movedAt);
        assertThat(room.facts().news().doubted()).isNotNull();
        assertThat(room.facts().asksARead()).isTrue();
    }

    @Test
    void afterAReadFoundItElsewhereItPaysNothingAndShowsNoMovement() {
        assertDoubted(playingToldAfter(read(ALBUM, Doing.STOPPED)), RoomFacts.NEVER);
    }

    @Test
    void afterAReadFoundItThereButNotPlaying() {
        assertDoubted(playingToldAfter(read(DIRECT, Doing.STOPPED)), RoomFacts.NEVER);
        assertDoubted(playingToldAfter(read(DIRECT, Doing.TRANSITIONING)), seconds(100));
    }

    @Test
    void theReadItAsksForDecides() {
        Room plays = playingToldAfter(read(DIRECT, Doing.STOPPED)).at(102, read(DIRECT, Doing.PLAYING));
        assertThat(plays.owed()).isNull();
        assertThat(plays.facts().asksARead()).isFalse();
        // Read playing there once, what it reports of it from then on counts.
        Room again = plays.at(103, report(DIRECT, Doing.PLAYING));
        assertThat(again.facts().asksARead()).isFalse();

        Room stands = playingToldAfter(read(DIRECT, Doing.STOPPED)).at(102, read(DIRECT, Doing.STOPPED));
        assertThat(stands.owed()).isNotNull();
        assertThat(stands.facts().asksARead()).isFalse();
    }

    @Test
    void aReadThatFoundItPlayingThereOrAFailedOneDoubtsNothing() {
        assertThat(playingToldAfter(read(DIRECT, Doing.PLAYING)).facts().asksARead()).isFalse();
        assertThat(playingToldAfter(look(Observation.none())).owed()).isNull();
    }

    @Test
    void aReadFromBeforeTheLoadSaysNothingOfIt() {
        Room room = room().pressed(0, true).at(0, read(ALBUM, Doing.PLAYING))
            .at(1, load(RoomEvent.By.PRESS, DIRECT, false)).answered(2, Delivery.ANSWERED, false)
            .at(40, report(DIRECT, Doing.PLAYING));

        assertThat(room.owed()).isNull();
    }

    @Test
    void ourPlayOnThatAddressStartsItAfresh() {
        Room room = loaded().at(100, read(DIRECT, Doing.STOPPED)).at(101, plainPlay(DIRECT))
            .answered(102, Delivery.ANSWERED, false).at(140, report(DIRECT, Doing.PLAYING));

        assertThat(room.owed()).isNull();
    }

    @Test
    void aStopReportedAfterSuchAReadIsNotHeldBack() {
        Room room = loaded().at(100, read(DIRECT, Doing.TRANSITIONING)).at(101, report(DIRECT, Doing.STOPPED));

        assertThat(room.facts().asksARead()).isFalse();
    }

    @Test
    void audioToAConnectionMadeSinceCountsAsEver() {
        Room room = room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, RELAY, false))
            .answered(1, Delivery.ANSWERED, false).reads(100, RELAY, Doing.STOPPED, nobody())
            .reports(101, RELAY, Doing.PLAYING, listening());
        assertThat(room.owed()).isNull();

        Room old = room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, RELAY, false))
            .answered(1, Delivery.ANSWERED, false).reads(100, RELAY, Doing.STOPPED, nobody())
            .reports(101, RELAY, Doing.PLAYING, oldListener());
        assertThat(old.owed()).isNotNull();
        assertThat(old.facts().asksARead()).isTrue();
    }

    @Test
    void theFirstReportOfASubscriptionMadeSinceTheReadCounts() {
        assertThat(firstToldAfterAReadAt100(101).owed()).isNull();
        // Made before the read, or in its very instant, it may tell of before.
        assertThat(firstToldAfterAReadAt100(100).owed()).isNotNull();
        assertThat(firstToldAfterAReadAt100(99).owed()).isNotNull();
    }

    private static Room firstToldAfterAReadAt100(long subscribed) {
        return loaded().at(100, read(DIRECT, Doing.STOPPED)).at(105, new RoomEvent.Seen(
            seen(DIRECT, Doing.PLAYING), nobody(), RoomEvent.From.REPORT, seconds(subscribed)));
    }
}
