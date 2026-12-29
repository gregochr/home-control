package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Undoing a stop seen in the app, which may race a press (docs/STEP-11.md 3.5). */
class IntentsTest {

    private static final PlayerId ONE = FakeIds.player(1);

    private static Intents.Intent pressed(Intents.Wants wants, long seq) {
        return new Intents.Intent(wants, new Mark(seq, seq), false, ONE, Set.of(ONE));
    }

    @ParameterizedTest
    @CsvSource({"SILENCE", "MUSIC"})
    void aPressThatArrivedSinceIsNotUndone(Intents.Wants since) {
        Intents intents = new Intents();
        intents.press(pressed(Intents.Wants.MUSIC, 1));
        intents.appStop(List.of(ONE), ONE, new Mark(2, 2));
        intents.press(pressed(since, 3));

        intents.undo(ONE);

        assertThat(intents.of(ONE)).map(held -> held.last()).contains(pressed(since, 3));
    }

    @Test
    void aStopOfMusicNobodyAskedForHereIsNotUndone() {
        Intents intents = new Intents();
        intents.appStop(List.of(ONE), ONE, new Mark(1, 1));

        intents.undo(ONE);

        assertThat(intents.of(ONE)).map(held -> held.last().wants()).contains(Intents.Wants.SILENCE);
    }

    /**
     * A toggle first taken for play, then sent as pause, is a pause made after the play before it, not after itself:
     * that play's music, heard late, still explains a change into playing.
     */
    @Test
    void aToggleSentAsPauseKeepsThePlayBeforeItNotItsOwnFirstReading() {
        Intents intents = new Intents();
        intents.press(pressed(Intents.Wants.MUSIC, 1));
        intents.press(pressed(Intents.Wants.MUSIC, 3));
        intents.press(pressed(Intents.Wants.SILENCE, 3));
        intents.sent(List.of(ONE), new Mark(3, 3), new Mark(4, 4));

        intents.playing(List.of(ONE), ONE, new Intents.Playing(new Mark(6, 6), true, 5, 2, false, 0));

        assertThat(intents.of(ONE)).map(held -> held.last().wants()).contains(Intents.Wants.SILENCE);
        assertThat(intents.of(ONE)).map(held -> held.play().at().seq()).contains(1L);
    }

    @Test
    void aPressThatWasTheFirstEverAndIsReadOtherwiseLeavesNothingOfItsFirstReading() {
        Intents intents = new Intents();
        intents.press(pressed(Intents.Wants.MUSIC, 3));
        intents.press(pressed(Intents.Wants.SILENCE, 3));

        assertThat(intents.of(ONE)).map(Intents.Held::play).isEmpty();
    }
}
