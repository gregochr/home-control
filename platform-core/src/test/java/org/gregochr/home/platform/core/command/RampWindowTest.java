package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What a ramp request may ask of time, on a manual wall clock. */
class RampWindowTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    private final ManualClock clock = new ManualClock(NOW);
    private final RampWindow window = new RampWindow(clock, Duration.ofHours(1), Duration.ofHours(4));

    private static JsonNode startAt(Instant at) {
        return MAPPER.readTree("{\"startAt\":\"" + at + "\"}");
    }

    @Test
    void theLongestRampIsWhatTheWindowWasGiven() {
        assertThat(window.maxDuration()).isEqualTo(Duration.ofHours(4));
    }

    @Test
    void nowIsTheWallClockAndFollowsIt() {
        assertThat(window.now()).isEqualTo(NOW);
        clock.advance(Duration.ofMinutes(3));
        assertThat(window.now()).isEqualTo(NOW.plus(Duration.ofMinutes(3)));
    }

    @Test
    void noStartAtMeansStartWhenAccepted() {
        assertThat(window.startAt(MAPPER.readTree("{}"))).isNull();
    }

    @Test
    void aStartExactlyAtBothEdgesIsAccepted() {
        assertThat(window.startAt(startAt(NOW.plus(Duration.ofHours(1))))).isEqualTo(NOW.plus(Duration.ofHours(1)));
        assertThat(window.startAt(startAt(NOW.minus(Duration.ofHours(4))))).isEqualTo(NOW.minus(Duration.ofHours(4)));
    }

    @Test
    void aStartOneSecondBeyondEitherEdgeIsRefused() {
        assertThatThrownBy(() -> window.startAt(startAt(NOW.plus(Duration.ofHours(1)).plusSeconds(1))))
            .isInstanceOfSatisfying(CommandRejectedException.class,
                e -> assertThat(e.problem().detail()).contains("startAt must be at most 60 minutes ahead"));
        assertThatThrownBy(() -> window.startAt(startAt(NOW.minus(Duration.ofHours(4)).minusSeconds(1))))
            .isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void theWindowFollowsTheClock() {
        Instant later = NOW.plus(Duration.ofHours(6));
        assertThatThrownBy(() -> window.startAt(startAt(later))).isInstanceOf(CommandRejectedException.class);
        clock.advance(Duration.ofHours(5));
        assertThat(window.startAt(startAt(later))).isEqualTo(later);
    }

    @Test
    void anInstantIsPastOnlyBeforeNow() {
        assertThat(window.past(NOW.minusMillis(1))).isTrue();
        assertThat(window.past(NOW)).isFalse();
        assertThat(window.past(NOW.plusMillis(1))).isFalse();
    }
}
