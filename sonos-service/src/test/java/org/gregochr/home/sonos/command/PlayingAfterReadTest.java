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
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/**
 * Section 24.1: a PLAYING report that names the address of a load of ours, told after a read that found the room at
 * another address, or not playing there, may have been sent before that read or after it. It pays nothing and shows
 * no movement, and a read says.
 */
class PlayingAfterReadTest {

    /**
     * A favourite pressed at 0 and loaded on the relay, the call without an answer, so that it may still land; then
     * the station's own address loaded over an album and answered.
     */
    private static Room loaded() {
        return unsureOnRelay().at(2, load(RoomEvent.By.PRESS, DIRECT, false)).answered(3, Delivery.ANSWERED, false);
    }

    private static Room unsureOnRelay() {
        return room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, RELAY, false))
            .answered(1, Delivery.UNSURE, false);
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
    void afterAReadFoundItThereStoppedPausedOrTheRoomEmpty() {
        assertDoubted(playingToldAfter(read(DIRECT, Doing.STOPPED)), RoomFacts.NEVER);
        assertDoubted(playingToldAfter(read(DIRECT, Doing.PAUSED)), RoomFacts.NEVER);
        assertDoubted(playingToldAfter(read("", Doing.STOPPED)), RoomFacts.NEVER);
    }

    @Test
    void aReadThatFoundItOpeningThereDeniesNothingWhichOpeningElsewhereDoes() {
        Room opening = playingToldAfter(read(DIRECT, Doing.TRANSITIONING));
        assertThat(opening.facts().asksARead()).isFalse();
        assertThat(opening.owed()).isNull();

        assertDoubted(playingToldAfter(read(ALBUM, Doing.TRANSITIONING)), seconds(100));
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
    void withNoCallElsewhereThatMayStillLandItIsNewerNewsAndCounts() {
        // Only the call to that very address is out or unsure.
        for (Room room : new Room[] {
            room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, DIRECT, false))
                .answered(1, Delivery.ANSWERED, false),
            room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, DIRECT, false))
                .answered(1, Delivery.UNSURE, false)}) {
            room.at(100, read(DIRECT, Doing.STOPPED)).at(101, report(DIRECT, Doing.PLAYING));

            assertThat(room.facts().asksARead()).isFalse();
            assertThat(room.owed()).isNull();
        }
    }

    @Test
    void aCallElsewhereStillOutCountsAsOneThatMayLand() {
        Room room = loaded().at(90, load(RoomEvent.By.PRESS, RELAY, false)).at(100, read(DIRECT, Doing.STOPPED))
            .at(101, report(DIRECT, Doing.PLAYING));

        assertThat(room.facts().news().doubted()).isNotNull();
    }

    @Test
    void anUnsureCallMayLandForTenMinutesFromItsSend() {
        // Section 26.2: told after the call's ten minutes, it is newer news (was: held when told at 601 s).
        Room within = loaded().at(598, read(DIRECT, Doing.STOPPED)).at(599, report(DIRECT, Doing.PLAYING));
        assertThat(within.facts().asksARead()).isTrue();

        Room after = loaded().at(600, read(DIRECT, Doing.STOPPED)).at(601, report(DIRECT, Doing.PLAYING));
        assertThat(after.facts().asksARead()).isFalse();
    }

    @Test
    void onceThatCallHasLandedALaterReadKeepsTheDoubt() {
        Room room = loaded().at(100, read(RELAY, Doing.STOPPED)).at(105, read(RELAY, Doing.STOPPED))
            .at(106, report(DIRECT, Doing.PLAYING));

        assertThat(room.facts().news().doubted()).isNotNull();
        assertThat(room.owed()).isNotNull();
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

        Room old = room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, DIRECT, false))
            .answered(1, Delivery.UNSURE, false).at(0, load(RoomEvent.By.PRESS, RELAY, false))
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

    /** A PLAYING held: told after a read that found the room stopped where the unsure call went. */
    private static Room held() {
        return loaded().at(100, read(RELAY, Doing.STOPPED)).at(101, report(DIRECT, Doing.PLAYING));
    }

    @Test
    void aStopOrPauseReportedAfterAHeldPlayingIsAChangeFromItAndAPersons() {
        for (Doing quiet : new Doing[] {Doing.STOPPED, Doing.PAUSED}) {
            Room room = held().at(102, report(DIRECT, quiet));

            assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
            assertThat(room.facts().asksARead()).isFalse();
            assertThat(room.facts().heardAt()).isEqualTo(RoomFacts.NEVER);
        }
    }

    @Test
    void thatStopIsAChangeAlsoWhereTheRoomWasAwayAndNothingWasSeenSince() {
        for (Doing quiet : new Doing[] {Doing.STOPPED, Doing.PAUSED}) {
            Room room = loaded().at(50, Rooms.offline(Doing.PLAYING)).at(100, read(RELAY, Doing.STOPPED));
            room.at(101, report(DIRECT, Doing.PLAYING)).at(102, report(DIRECT, quiet));

            assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
        }
    }

    @Test
    void aStopElsewhereOrAFirstReportOrOneWithNothingHeldIsAsEver() {
        assertThat(held().at(102, report(ALBUM, Doing.STOPPED)).facts().last()).isEqualTo(Last.MUSIC);
        RoomEvent first = new RoomEvent.Seen(seen(DIRECT, Doing.STOPPED), nobody(), RoomEvent.From.REPORT,
            seconds(102));
        assertThat(held().at(103, first).facts().last()).isEqualTo(Last.MUSIC);
        Room nothing = loaded().at(100, read(RELAY, Doing.STOPPED)).at(102, report(DIRECT, Doing.STOPPED));
        assertThat(nothing.facts().last()).isEqualTo(Last.MUSIC);
    }

    /** Section 26.2: the call was sent at 0, so from 600 s it may land no more, and the denial ends with it. */
    @Test
    void aDenialEndsWithTheCallItWasFor() {
        Room counts = loaded().at(5, read(DIRECT, Doing.STOPPED)).at(3000, read(DIRECT, Doing.STOPPED))
            .at(3001, report(DIRECT, Doing.PLAYING));

        assertThat(counts.facts().asksARead()).isFalse();
        assertThat(counts.owed()).isNull();
    }

    @Test
    void soItDoesWithNoReadSinceTheCallAged() {
        Room counts = loaded().at(5, read(DIRECT, Doing.STOPPED)).at(600, report(DIRECT, Doing.PLAYING));

        assertThat(counts.facts().asksARead()).isFalse();
        assertThat(counts.owed()).isNull();
    }

    @Test
    void aSecondSoonerTheCallMayStillLandAndThePlayingIsHeld() {
        assertDoubted(loaded().at(5, read(DIRECT, Doing.STOPPED)).at(599, report(DIRECT, Doing.PLAYING)),
            RoomFacts.NEVER);
    }

    /** It played when it said so, call or no call: the stop after it is still a person's. */
    @Test
    void aStopAfterAHeldPlayingCountsThoughTheCallHasEndedSince() {
        Room stopped = loaded().at(5, read(DIRECT, Doing.STOPPED)).at(599, report(DIRECT, Doing.PLAYING))
            .at(700, report(DIRECT, Doing.STOPPED));

        assertThat(stopped.facts().last()).isEqualTo(Last.SILENCE);
    }
}
