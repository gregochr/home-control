package org.gregochr.home.sonos.state.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.gregochr.home.sonos.room.RoomState;
import org.junit.jupiter.api.Test;

/**
 * ADR-0045, what this service has sent: a stream's title is stood by only for the coordinator's own play of an address
 * sent under that one title, and two favourites at one address are never told apart.
 */
class TitleStories {

    @Test
    void theTitleOfAPlayThatAnsweredIsStoodBy() {
        Run run = played(Run::drain);
        assertThat(unknown(run)).doesNotContain("streamTitle");
    }

    @Test
    void anAddressSentUnderTwoTitlesHasNoneThatIsStoodBy() {
        Run run = played(ran -> ran.play(ran.anchor(), World.PLAYED, "Played again"));
        assertThat(unknown(run)).contains("streamTitle");
    }

    @Test
    void anotherRoomsStartOfWhatWasPlayedHasNoTitleThatIsStoodBy() {
        Run run = Run.story(1, ran -> {
            World world = ran.world();
            ran.pass(700, false);
            ran.play(ran.anchor(), World.PLAYED);
            World.Speaker other = world.speaker(ran.anchor() == 1 ? 2 : 1);
            world.log("story: the app loads the same address in another room");
            other.playedUri = World.PLAYED;
            other.media = World.Media.HTTP_STREAM;
            world.changed(other, Oracle.Svc.AV, true);
            ran.deliverAll();
            ran.pass(10, false);
            ran.expect(((RoomState) ran.published("rooms/" + World.roomKey(other.number))).unknown().names()
                .contains("streamTitle"), "the other room's title is not stood by");
        });
        assertThat(run.fault).isNull();
    }

    /** "Two or more favourites in the list held that play from one address are never told apart." */
    @Test
    void twoFavouritesAtOneAddressAreNeverToldApart() {
        Run run = Run.story(1, ran -> {
            World world = ran.world();
            ran.pass(700, false);
            World.Speaker player = world.speaker(ran.anchor());
            player.media = World.Media.RADIO_FAV;
            world.changed(player, Oracle.Svc.AV, true);
            world.twinFavourite = true;
            world.speakers.forEach(speaker -> world.changed(speaker, Oracle.Svc.CD, true));
            ran.deliverAll();
            ran.pass(700, false);
            ran.expect(unknown(ran).contains("favourite"), "neither favourite is said");
        });
        assertThat(run.fault).isNull();
    }

    /**
     * "An address this run had noted as sent before that word is not found by it": a speaker that answers only after
     * this run sent the address to another leaves that other's title stood by.
     */
    @Test
    void aFirstWordAfterTheAddressWasSentDoesNotFindIt() {
        boolean[] set = {false};
        Run run = Run.story(1, where -> {
            if (!set[0]) {
                set[0] = true;
                World.Speaker late = Run.starting.world().speaker(2);
                late.playedUri = World.PLAYED;
                late.media = World.Media.HTTP_STREAM;
                late.mode = World.Mode.REFUSED;
            }
        }, ran -> {
            ran.pass(40, false);
            ran.play(1, World.PLAYED);
            ran.world().log("story: the speaker that was loaded with it all along answers");
            ran.world().speaker(2).mode = World.Mode.OK;
            ran.pass(700, false);
        });
        assertThat(run.fault).isNull();
        assertThat(((RoomState) run.published("rooms/" + World.roomKey(1))).streamTitle()).isEqualTo("Played here");
        assertThat(unknownOf(run, 1)).doesNotContain("streamTitle");
    }

    private static List<String> unknownOf(Run run, int player) {
        return ((RoomState) run.published("rooms/" + World.roomKey(player))).unknown().names();
    }

    private interface Then {
        void on(Run run);
    }

    private static Run played(Then then) {
        Run run = Run.story(1, ran -> {
            ran.pass(700, false);
            ran.play(ran.anchor(), World.PLAYED);
            then.on(ran);
            ran.pass(10, false);
        });
        assertThat(run.fault).isNull();
        return run;
    }

    private static List<String> unknown(Run run) {
        return ((RoomState) run.published("rooms/" + World.roomKey(run.anchor()))).unknown().names();
    }
}
