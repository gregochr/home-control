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
}
