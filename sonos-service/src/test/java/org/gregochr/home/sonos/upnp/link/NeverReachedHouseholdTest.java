package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * With eventing off, a household whose speakers were found and never once reached is lost when the last of them has
 * been checked (ADR-0045).
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class NeverReachedHouseholdTest {

    private static final List<String> GROUPING = List.of("playersFound", "lounge coordinator", "lounge members",
        "kitchen coordinator", "kitchen members", "office coordinator", "office members");

    private NobodyLeftRig rig;

    @AfterEach
    @Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void stop() {
        rig.close();
    }

    /**
     * What two of the three say, the third, and the deadline of a check. Only one is silent: a silent check costs its
     * deadline in real time, so that case has a short one. A refusal too slow for it is one more silence, and two
     * silences settle a player as a refusal does.
     */
    private static Stream<Arguments> failures() {
        FakeSpeaker.Reply refused = new FakeSpeaker.Reset();
        FakeSpeaker.Reply disabled = new FakeSpeaker.Answer(401, "");
        Duration usual = Duration.ofMillis(500);
        return Stream.of(
            Arguments.of(Named.of("refused connections", refused), refused, usual),
            Arguments.of(Named.of("401", disabled), disabled, usual),
            Arguments.of(Named.of("two silences for the last", refused),
                new FakeSpeaker.Held(new CountDownLatch(1), refused), Duration.ofMillis(40)));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void theGroupingIsNotStoodByOnceEveryCheckHasFailed(FakeSpeaker.Reply two, FakeSpeaker.Reply third,
                                                        Duration deadline) {
        rig = new NobodyLeftRig(found -> {
            found.onlyFound(found.numbers.get(0), two);
            found.onlyFound(found.numbers.get(1), two);
            found.onlyFound(found.numbers.get(2), third);
        }, TestTimings.checking(deadline));

        // no longer than it takes: each silent check costs its deadline
        for (int step = 0; step < 12 && rig.household.isEmpty(); step++) {
            rig.scheduler.advance(PlayerHealth.SILENCE_APART);
        }

        assertThat(rig.named()).containsAll(GROUPING);
        assertThat(rig.home().playersFound()).isEqualTo(3);
        assertThat(rig.room("lounge").members()).containsExactly(rig.room("lounge").coordinator());
        assertThat(rig.household).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void oneThatAnswersAmongOthersThatDoNotLosesNothingAtAnyMoment(int answering) {
        rig = new NobodyLeftRig(found -> {
            found.numbers.forEach(number -> found.onlyFound(number, new FakeSpeaker.Reset()));
            found.answers(answering);
        }, TestTimings.normal());

        rig.pass(Duration.ofSeconds(90));

        assertThat(rig.named()).doesNotContainAnyElementsOf(GROUPING);
        assertThat(rig.household).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void theFirstToAnswerGivesTheGroupingBack(int answering) {
        rig = new NobodyLeftRig(found -> found.numbers.forEach(
            number -> found.onlyFound(number, new FakeSpeaker.Reset())), TestTimings.normal());
        rig.pass(Duration.ofSeconds(60));
        assertThat(rig.named()).containsAll(GROUPING);

        rig.answers(answering);
        rig.pass(Duration.ofSeconds(120));

        assertThat(rig.named()).isEmpty();
    }
}
