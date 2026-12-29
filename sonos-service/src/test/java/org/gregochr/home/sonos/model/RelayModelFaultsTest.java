package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_GROUP;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_PLAY;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_UNGROUP;
import static org.gregochr.home.sonos.model.Scenario.Kind.CRASH;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_FAVOURITE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_PAUSE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_PLAY;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_TOGGLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_UNGROUP;
import static org.gregochr.home.sonos.model.Scenario.Kind.FAIL_AFTER;
import static org.gregochr.home.sonos.model.Scenario.Kind.FAIL_BEFORE;
import static org.gregochr.home.sonos.model.Scenario.Kind.HOLLOW;
import static org.gregochr.home.sonos.model.Scenario.Kind.LOSE_REPORTS;
import static org.gregochr.home.sonos.model.Scenario.Kind.RESTART;
import static org.gregochr.home.sonos.model.Scenario.Kind.SAYS_AGAIN;
import static org.gregochr.home.sonos.model.Scenario.Kind.UNREACHABLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.VANISH;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Each known fault under its name, as its shortest steps; a number named beside it is the seed that found it. The
 * steps outlast a change of the generator, which a seed alone does not. Which of two reports arrives first still
 * depends on the delays drawn, so each is played with delays that were seen to fail on a build that has the fault (the
 * fix reverted, or a like fault put back by hand: a "stand-in", which proves less) and to pass without it.
 */
class RelayModelFaultsTest {

    private static Scenario.Event at(long gap, Scenario.Kind kind, int room, int value) {
        return new Scenario.Event(gap, kind, room, value);
    }

    private static void holds(List<Long> delays, int rooms, Scenario.Event... events) {
        for (long delay : delays) {
            World world = Sim.run(new Scenario(delay, rooms, List.of(events)));
            assertThat(world.broken).as("seed %d%n%s", delay, String.join("\n", world.timeline())).isEmpty();
        }
    }

    /** Seed 707; fix 28280aba reverted. */
    @Test
    void aRoomWhosePauseTimedOutIsNotMoved() {
        holds(List.of(23L, 25L, 28L, 31L), 1, at(0, DECK_FAVOURITE, 1, 0),
            at(800, FAIL_BEFORE, 1, 323),
            at(0, DECK_PAUSE, 1, 849));
    }

    /** Seed 3887; fix 82768605 reverted. */
    @Test
    void aRoomWhosePauseWasRefusedAsOfflineIsNotMoved() {
        holds(List.of(72L, 93L, 101L, 115L), 2, at(0, DECK_FAVOURITE, 1, 0),
            at(90000, CRASH, 1, 919),
            at(300, DECK_FAVOURITE, 1, 0),
            at(300, SAYS_AGAIN, 1, 0),
            at(6000, UNREACHABLE, 1, 53),
            at(0, DECK_PAUSE, 1, 457));
    }

    /** Seed 441; fix b54ce387 reverted. */
    @Test
    void aLoadThatNeverArrivedLeavesTheAddressThereWas() {
        holds(List.of(10L, 51L, 163L, 170L), 3, at(0, DECK_FAVOURITE, 1, 0),
            at(-501, FAIL_BEFORE, 1, 234),
            at(25000, DECK_PAUSE, 1, 103));
    }

    /** Seed 12; fix a42a68b0 put back. */
    @Test
    void aSpeakerThatConnectsJustBeforeTheSendIsNotLoadedOverItsSound() {
        holds(List.of(23L), 2, at(0, DECK_FAVOURITE, 1, 0),
            at(0, DECK_UNGROUP, 2, 301),
            at(90000, UNREACHABLE, 2, 710));
    }

    /** Seed 224; fix ea004624 put back. */
    @Test
    void aRoomWhoseToggleWasSentAsAPauseThatFailedIsNotMoved() {
        holds(List.of(36L, 41L, 92L, 115L), 2, at(0, DECK_FAVOURITE, 1, 0),
            at(6000, FAIL_BEFORE, 1, 774),
            at(800, DECK_TOGGLE, 1, 168));
    }

    /**
     * Seed 3664, a silence that never reached the speaker ends what is owed (stand-in). Its whole run: cut short it
     * breaks the same rule on today's service too, so no short story of it proves anything. Not shown red since the
     * draws were split by purpose: a seed no longer tells that story, and none of 4000 finds the fault.
     */
    @Test
    void aSilenceThatNeverReachedTheSpeakerDoesNotEndWhatIsOwed() {
        World world = Sim.run(Scenario.of(3664));
        assertThat(world.broken).as("seed 3664%n%s", String.join("\n", world.timeline())).isEmpty();
    }

    /** Seed 871; a pause seen to take is ignored (stand-in). */
    @Test
    void aPauseThatTookIsNotReadAsAnEarlierPlay() {
        holds(List.of(871L, 3L, 6L, 10L), 2, at(0, DECK_FAVOURITE, 1, 0),
            at(800, DECK_PAUSE, 1, 397),
            at(12000, APP_PLAY, 1, 628),
            at(40000, VANISH, 1, 395));
    }

    /** Seed 61; a wish for a vanished room is not written down (stand-in). */
    @Test
    void aWishForAVanishedRoomIsNotForgotten() {
        holds(List.of(61L, 3L, 6L, 10L), 2, at(0, DECK_FAVOURITE, 1, 0),
            at(40000, VANISH, 1, 610),
            at(6000, DECK_PAUSE, 1, 426));
    }

    /** Seed 724; the gate is not asked before the station load (stand-in). */
    @Test
    void aStopBeforeTheStationLoadIsNotUndone() {
        holds(List.of(1L, 2L, 3L, 4L), 3, at(0, DECK_FAVOURITE, 1, 0),
            at(-1, FAIL_BEFORE, 1, 905),
            at(-1, DECK_PAUSE, 1, 332));
    }

    /** Seed 173; our load's own early STOPPED taken as a person's (stand-in). */
    @Test
    void ourLoadsEarlyStopIsNobodysStop() {
        holds(List.of(173L, 6L, 11L, 15L), 2, at(0, DECK_FAVOURITE, 1, 0),
            at(12000, FAIL_AFTER, 2, 444),
            at(4000, DECK_PLAY, 1, 186),
            at(-1, FAIL_BEFORE, 1, 863),
            at(4000, HOLLOW, 1, 840));
    }

    /** Seed 1177; our load's own late STOPPED not doubted (stand-in). */
    @Test
    void ourLoadsLateStopIsNobodysStop() {
        holds(List.of(442L, 1968L), 2, at(0, DECK_FAVOURITE, 1, 0),
            at(0, APP_GROUP, 2, 0),
            at(800, DECK_FAVOURITE, 1, 0),
            at(12000, APP_UNGROUP, 1, 347));
    }

    /** Seed 1466; the replaced address's PLAYING counted (stand-in). */
    @Test
    void theOldStationsPlayingSaysNothingOfTheNewLoad() {
        holds(List.of(1L, 43L, 62L, 81L), 3, at(0, DECK_FAVOURITE, 1, 0),
            at(2000, LOSE_REPORTS, 1, 961),
            at(-5001, FAIL_BEFORE, 1, 779),
            at(12000, DECK_PAUSE, 1, 338),
            at(2000, APP_PLAY, 1, 288),
            at(40000, RESTART, 1, 882));
    }

    /** No seed of 4000 found it; a stand-in: no heir takes the debt of a coordinator that leaves. */
    @Test
    void theDebtOfACoordinatorThatLeavesGoesToItsHeir() {
        holds(List.of(14L, 39L, 82L, 95L), 2, at(0, DECK_FAVOURITE, 1, 0), at(20_000, APP_GROUP, 2, 0), at(5_000,
            UNREACHABLE, 1, 200),
            at(2_000, APP_UNGROUP, 1, 0));
    }
}
