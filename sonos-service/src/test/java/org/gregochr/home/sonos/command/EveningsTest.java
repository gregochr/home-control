package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evenings;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/** The acceptance evenings, against the decision and its records. */
class EveningsTest {

    @TestFactory
    Stream<DynamicTest> evenings() {
        String only = System.getProperty("evening");
        return Evenings.all().stream().filter(evening -> only == null || List.of(only.split(",")).contains(evening.id()))
            .map(evening -> DynamicTest.dynamicTest(evening.id() + " " + evening.title(), () -> check(evening)));
    }

    private static void check(Evening evening) {
        EveningPlayer.Result result = new EveningPlayer(evening, EveningV1Brain::new).play();
        assertThat(result.heard()).as("%s heard, after %d restores", evening.id(), result.restores())
            .containsExactlyInAnyOrderEntriesOf(evening.heard());
        if (evening.restores() != Evening.ANY) {
            assertThat(result.restores()).as("%s restores", evening.id()).isEqualTo(evening.restores());
        }
    }
}
