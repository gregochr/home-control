package org.gregochr.home.platform.core.liveness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class LivenessRegistryTest {

    private final LivenessRegistry registry = new LivenessRegistry();
    private final List<LivenessReport> notified = new ArrayList<>();

    @Test
    void livenessRulesAreEnforced() {
        assertThat(Liveness.OK.healthy()).isTrue();
        assertThat(Liveness.OK.reason()).isNull();
        assertThat(Liveness.failing("worker dead").healthy()).isFalse();
        assertThat(Liveness.failing("worker dead").reason()).isEqualTo("worker dead");
        assertThatIllegalArgumentException().isThrownBy(() -> new Liveness(true, "why"))
            .withMessage("A healthy check has no reason");
        assertThatNullPointerException().isThrownBy(() -> Liveness.failing(null)).withMessage("reason");
    }

    @Test
    void anEmptyRegistryIsHealthy() {
        LivenessReport report = registry.evaluate();
        assertThat(report.checks()).isEmpty();
        assertThat(report.healthy()).isTrue();
    }

    @Test
    void evaluatesEveryCheckAndReportsInNameOrder() {
        registry.register("worker", () -> Liveness.OK);
        registry.register("listener", () -> Liveness.failing("not bound"));
        registry.register("events", () -> Liveness.OK);
        LivenessReport report = registry.evaluate();
        assertThat(report.checks()).containsExactly(
            Map.entry("events", Liveness.OK),
            Map.entry("listener", Liveness.failing("not bound")),
            Map.entry("worker", Liveness.OK));
        assertThat(report.healthy()).isFalse();
    }

    @Test
    void checksAreComputedOnEveryEvaluation() {
        AtomicReference<Liveness> state = new AtomicReference<>(Liveness.OK);
        registry.register("worker", state::get);
        assertThat(registry.evaluate().healthy()).isTrue();
        state.set(Liveness.failing("stuck"));
        assertThat(registry.evaluate().healthy()).isFalse();
    }

    @Test
    void aCheckThatThrowsFailsWithTheClassButNotTheMessage() {
        registry.register("worker", () -> {
            throw new IllegalStateException("secret detail");
        });
        LivenessReport report = registry.evaluate();
        assertThat(report.checks().get("worker")).isEqualTo(Liveness.failing("check threw IllegalStateException"));
    }

    @Test
    void aCheckThatReturnsNullFails() {
        registry.register("worker", () -> null);
        assertThat(registry.evaluate().checks().get("worker"))
            .isEqualTo(Liveness.failing("check threw NullPointerException"));
    }

    @Test
    void listenersHearOnlyAboutChangesOfTheOverallHealth() {
        AtomicReference<Liveness> state = new AtomicReference<>(Liveness.OK);
        registry.register("worker", state::get);
        registry.addListener(notified::add);

        registry.evaluate();
        assertThat(notified).isEmpty();

        state.set(Liveness.failing("stuck"));
        LivenessReport failing = registry.evaluate();
        assertThat(notified).containsExactly(failing);

        state.set(Liveness.failing("stuck for another reason"));
        registry.evaluate();
        assertThat(notified).hasSize(1);

        state.set(Liveness.OK);
        LivenessReport recovered = registry.evaluate();
        assertThat(notified).containsExactly(failing, recovered);
        assertThat(recovered.healthy()).isTrue();
    }

    @Test
    void everyListenerIsTold() {
        List<LivenessReport> second = new ArrayList<>();
        registry.register("worker", () -> Liveness.failing("stuck"));
        registry.addListener(notified::add);
        registry.addListener(second::add);
        registry.evaluate();
        assertThat(notified).hasSize(1);
        assertThat(second).hasSize(1);
    }

    @Test
    void refusesADuplicateName() {
        registry.register("worker", () -> Liveness.OK);
        assertThatIllegalArgumentException().isThrownBy(() -> registry.register("worker", () -> Liveness.OK))
            .withMessage("Liveness check 'worker' is already registered");
    }

    @Test
    void refusesMissingArguments() {
        assertThatNullPointerException().isThrownBy(() -> registry.register(null, () -> Liveness.OK))
            .withMessage("name");
        assertThatNullPointerException().isThrownBy(() -> registry.register("a", null)).withMessage("check");
        assertThatNullPointerException().isThrownBy(() -> registry.addListener(null)).withMessage("listener");
    }

    @Test
    void aListenerThatThrowsDoesNotStopTheOthersOrTheEvaluation() {
        registry.register("worker", () -> Liveness.failing("stuck"));
        registry.addListener(report -> {
            throw new IllegalStateException("listener bug");
        });
        registry.addListener(notified::add);
        LivenessReport report = registry.evaluate();
        assertThat(notified).containsExactly(report);
        assertThat(report.healthy()).isFalse();
    }
}
