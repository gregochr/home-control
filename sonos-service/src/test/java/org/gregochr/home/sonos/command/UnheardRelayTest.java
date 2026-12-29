package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.OTHER_RELAY;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/** Row 15: what an unanswered load was to replace still plays, unless that is a relay address nobody hears. */
class UnheardRelayTest {

    private static Room unsureOver(String replaced) {
        return room().pressed(0, true)
            .at(0, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, DIRECT, Loaded.DIRECT, replaced, true, 0))
            .answered(0, Delivery.UNSURE, false);
    }

    @Test
    void aRelayOfOursWithNoListenerIsSentOver() {
        for (Doing doing : new Doing[] {Doing.PLAYING, Doing.TRANSITIONING}) {
            assertThat(unsureOver(OTHER_RELAY).decide(70, seen(OTHER_RELAY, doing), nobody()))
                .isInstanceOf(Restore.Send.class);
        }
    }

    @Test
    void oneThatAListenerHearsIsLeftToPlay() {
        assertThat(unsureOver(OTHER_RELAY).decide(70, seen(OTHER_RELAY, Doing.PLAYING), listening()))
            .isInstanceOf(Restore.Wait.class);
    }

    @Test
    void anythingElseThatStillPlaysIsLeftToPlay() {
        assertThat(unsureOver(ALBUM).decide(70, seen(ALBUM, Doing.PLAYING), nobody()))
            .isInstanceOf(Restore.Wait.class);
    }
}
