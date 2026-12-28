package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_PAUSE;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_PLAY;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_STOP;
import static org.gregochr.home.sonos.model.Scenario.Kind.CRASH;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_FAVOURITE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_PAUSE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_PLAY;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_TOGGLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.FAIL_AFTER;
import static org.gregochr.home.sonos.model.Scenario.Kind.RESTART;
import static org.gregochr.home.sonos.model.Scenario.Kind.SETTLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.STALL;
import static org.gregochr.home.sonos.model.Scenario.Kind.STATION_SILENT;
import static org.gregochr.home.sonos.model.Scenario.Kind.UNREACHABLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.VANISH;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Sequences the model has found broken, or that reviewers found by hand, each as a story. A story is played over a
 * fixed set of delays, since which of two reports arrives first decides what happens.
 */
class RelayModelStoriesTest {

    private static final int DELAYS = 40;

    private static Scenario.Event at(long gap, Scenario.Kind kind) {
        return new Scenario.Event(gap, kind, 1, 0);
    }

    private static Scenario.Event at(long gap, Scenario.Kind kind, int value) {
        return new Scenario.Event(gap, kind, 1, value);
    }

    private static void holds(Scenario.Event... events) {
        for (long seed = 1; seed <= DELAYS; seed++) {
            World world = Sim.run(new Scenario(seed, 1, List.of(events)));
            assertThat(world.broken).as("seed %d%n%s", seed, String.join("\n", world.timeline())).isEmpty();
        }
    }

    @Test
    void anAppPlayAfterARefusedPauseSurvivesARestart() {
        holds(at(0, DECK_FAVOURITE), at(20_000, APP_STOP), at(5_000, UNREACHABLE, 200), at(3_000, DECK_PAUSE),
            at(25_000, APP_PLAY), at(8_000, RESTART));
    }

    @Test
    void anAppPlayAfterAPauseOfAStoppedRoomCountsAsMusicWanted() {
        holds(at(0, DECK_FAVOURITE), at(20_000, APP_STOP), at(5_000, DECK_PAUSE), at(5_000, APP_PLAY),
            at(15_000, STATION_SILENT));
    }

    @Test
    void anAppPlayAfterASilentLoadCountsAsMusicWanted() {
        holds(at(0, DECK_FAVOURITE), at(20_000, APP_PAUSE), at(40_000, SETTLE), at(400_000, APP_PLAY),
            at(15_000, STATION_SILENT));
    }

    @Test
    void anAppStopWhileOurLoadWaitsIsNotUndone() {
        holds(at(0, DECK_FAVOURITE), at(11_000, STALL, 300), at(2_000, APP_STOP));
    }

    @Test
    void aResumedRoomThatNeverReconnectsGetsItsMusicBack() {
        holds(at(0, DECK_FAVOURITE), at(90_000, DECK_TOGGLE), at(300, DECK_TOGGLE));
        holds(at(0, DECK_FAVOURITE), at(12_000, DECK_PAUSE), at(0, DECK_PLAY));
    }

    @Test
    void aSpeakerThatVanishesDuringAMoveGetsItsMusicBack() {
        holds(at(0, DECK_FAVOURITE), at(12_000, FAIL_AFTER), at(100, VANISH, 175));
    }

    @Test
    void aPlayJustAfterACrashBringsMusic() {
        holds(at(0, DECK_FAVOURITE), at(40_000, CRASH), at(2_000, DECK_TOGGLE));
    }

    @Test
    void aRefusedPauseIsNotUndoneByLateReportsOfOurMove() {
        holds(at(0, DECK_FAVOURITE), at(12_000, UNREACHABLE, 74), at(800, DECK_PAUSE), at(25_000, RESTART));
    }

    @Test
    void aPauseAndPlayOfAMovedRoomThatNeverReconnectsBringsMusic() {
        holds(at(0, DECK_FAVOURITE), at(90_000, DECK_PAUSE), at(300, DECK_PLAY));
    }
}
