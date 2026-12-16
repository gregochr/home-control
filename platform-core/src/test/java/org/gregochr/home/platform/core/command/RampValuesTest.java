package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

/** The small value types of the ramp runner, and the default of {@link CommandSpec#onRamp}. */
class RampValuesTest {

    private static final CommandId RAMP = new CommandId(new UUID(3, 3));
    private static final CommandFamily LIGHTING = CommandFamily.of("lighting");

    @Test
    void aStepAndAnEndHaveNoTargetAndAHoldCarriesItsOwn() {
        RampPoint step = RampPoint.of(RAMP, 5, RampPoint.Kind.STEP);
        RampPoint hold = RampPoint.hold(RAMP, 6, new RampPoint.Hold(100, 300, LIGHTING));

        assertThat(step.target()).isEmpty();
        assertThat(step.name()).isEqualTo("ramp-step");
        assertThat(RampPoint.of(RAMP, 5, RampPoint.Kind.END).name()).isEqualTo("ramp-end");
        assertThat(hold.target().orElseThrow().mirek()).isEqualTo(300);
        assertThat(hold.plannedTick()).isEqualTo(6);
        assertThat(hold.rampId()).isEqualTo(RAMP);
        assertThat(hold).hasToString("ramp-hold of " + RAMP);
    }

    @Test
    void aPointIsNobodysCommand() {
        RampPoint point = RampPoint.of(RAMP, 5, RampPoint.Kind.STEP);

        assertThat(point.family()).isEmpty();
        assertThat(point.dependsOn()).isEmpty();
        assertThat(point.readsAtRunTime()).isFalse();
        assertThat(point.staleAfter()).isEmpty();
        assertThat(point.covers(point)).isFalse();
        assertThat(point.combineWith(point)).isEmpty();
        assertThat(point.onRamp(LIGHTING)).isSameAs(RampEffect.NONE);
        Object probe = new Object();
        assertThat(point.desired(probe)).isSameAs(probe);
    }

    @Test
    void aPointIsFencedForGoodOnceTheRampItBelongsToIsGone() {
        RampPoint point = RampPoint.of(RAMP, 5, RampPoint.Kind.STEP);
        assertThat(point.fenced()).isFalse();

        point.fence();

        assertThat(point.fenced()).isTrue();
    }

    @Test
    void aPointAndAHoldRefuseWhatIsNotTheirs() {
        assertThatThrownBy(() -> RampPoint.of(RAMP, 5, RampPoint.Kind.HOLD)).isInstanceOf(
            IllegalArgumentException.class);
        assertThatNullPointerException().isThrownBy(() -> RampPoint.of(null, 5, RampPoint.Kind.STEP));
        assertThatNullPointerException().isThrownBy(() -> RampPoint.of(RAMP, 5, null));
        assertThatNullPointerException().isThrownBy(() -> RampPoint.hold(RAMP, 5, null));
        assertThatNullPointerException().isThrownBy(() -> new RampPoint.Hold(1, null, null));
    }

    @Test
    void theWatchResultsAndEffectsRefuseMissingParts() {
        assertThatNullPointerException().isThrownBy(() -> new WatchResult.Cancel(null));
        assertThatNullPointerException().isThrownBy(() -> new RampEffect.Cancel(null));
        assertThatNullPointerException().isThrownBy(() -> new RampEffect.Rebase(null));
        assertThat(RampWatch.NEVER.onReport(null, null, null)).isSameAs(WatchResult.NONE);
        assertThat(new RampEffect.Rebase(applied -> (Integer) applied).unitsOf().applyAsInt(7)).isEqualTo(7);
    }

    @Test
    void aRampStartCopiesItsCollectionsAndKnowsWhenItChangesNothing() {
        RampPlan flat = RampPlan.ofValues(Curve.LINEAR, RampRig.GLIDING, 50, 50, 300, 300, 1_000);
        RampPlan warmer = RampPlan.ofValues(Curve.LINEAR, RampRig.GLIDING, 50, 50, 300, 400, 1_000);
        RampPlan lower = RampPlan.ofValues(Curve.LINEAR, RampRig.GLIDING, 50, 40, null, null, 1_000);
        ResourceId room = QueueHarness.room("lounge");
        List<ResourceId> overlaps = new java.util.ArrayList<>(List.of(room));

        RampStart start = new RampStart("k", "f", flat, Instant.EPOCH, 0, 50, false, false, Set.of(room), overlaps);
        overlaps.clear();

        assertThat(start.overlaps()).containsExactly(room);
        assertThat(start.noop()).isTrue();
        assertThat(new RampStart("k", "f", warmer, Instant.EPOCH, 0, 50, false, false, Set.of(), List.of()).noop())
            .isFalse();
        assertThat(new RampStart("k", "f", lower, Instant.EPOCH, 0, 50, false, false, Set.of(), List.of()).noop())
            .isFalse();
        assertThatNullPointerException().isThrownBy(() -> new RampStart(null, "f", flat, Instant.EPOCH, 0, 50, false,
            false, Set.of(), List.of()));
        assertThatNullPointerException().isThrownBy(() -> new RampStart("k", null, flat, Instant.EPOCH, 0, 50, false,
            false, Set.of(), List.of()));
        assertThatNullPointerException().isThrownBy(() -> new RampStart("k", "f", null, Instant.EPOCH, 0, 50, false,
            false, Set.of(), List.of()));
        assertThatNullPointerException().isThrownBy(() -> new RampStart("k", "f", flat, null, 0, 50, false, false,
            Set.of(), List.of()));
    }

    @Test
    void aRampStartedInTheFutureOrThePastHasItsTickThatFarFromNow() {
        ManualClock clock = new ManualClock();
        ExecutionContext context = ExecutionContext.of(null, null, QueueHarness.room("lounge"), clock,
            clock.ticker(), Duration.ofSeconds(30));
        long now = clock.ticker().getAsLong();

        assertThat(RampClock.startTick(context, clock.instant())).isEqualTo(now);
        assertThat(RampClock.startTick(context, clock.instant().plusSeconds(90))).isEqualTo(now
            + Duration.ofSeconds(90).toNanos());
        assertThat(RampClock.startTick(context, clock.instant().minusMillis(1_500))).isEqualTo(now
            - Duration.ofMillis(1_500).toNanos());
    }

    @Test
    void anOngoingRampHasNoEventBecauseItIsInstalledAndNeverSettled() {
        RampPlan flat = RampPlan.ofValues(Curve.LINEAR, RampRig.GLIDING, 50, 50, null, null, 1_000);
        Outcome.Ongoing ongoing = new Outcome.Ongoing(new RampStart("k", "f", flat, Instant.EPOCH, 0, 50, false,
            false, Set.of(), List.of()));

        assertThatThrownBy(() -> ongoing.event(RAMP, "ramp")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void byDefaultACommandOfTheRampsFamilyOverridesItAndOthersLeaveItAlone() {
        CommandSpec same = FakeCommandSpec.named("a").family("lighting").build();
        CommandSpec other = FakeCommandSpec.named("b").family("volume").build();
        CommandSpec none = FakeCommandSpec.named("c").build();

        assertThat(same.onRamp(LIGHTING)).isEqualTo(new RampEffect.Cancel(CancelReason.OVERRIDDEN));
        assertThat(other.onRamp(LIGHTING)).isSameAs(RampEffect.NONE);
        assertThat(none.onRamp(LIGHTING)).isSameAs(RampEffect.NONE);
    }

    @Test
    void aRampCommandWithoutAFamilyBreaksTheInvariantsAtEnqueue() {
        RampRig rig = new RampRig("lounge");
        RampCommand noFamily = new RampCommand() {
            @Override
            public String rampKey() {
                return "k";
            }

            @Override
            public String fingerprint() {
                return "f";
            }

            @Override
            public String name() {
                return "ramp";
            }

            @Override
            public java.util.Optional<CommandFamily> family() {
                return java.util.Optional.empty();
            }

            @Override
            public Set<CommandFamily> dependsOn() {
                return Set.of();
            }

            @Override
            public boolean readsAtRunTime() {
                return false;
            }

            @Override
            public java.util.Optional<Duration> staleAfter() {
                return java.util.Optional.empty();
            }

            @Override
            public boolean covers(CommandSpec earlier) {
                return false;
            }

            @Override
            public java.util.Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
                return java.util.Optional.empty();
            }

            @Override
            public Object desired(Object before) {
                return before;
            }
        };

        assertThatThrownBy(() -> rig.h.enqueue("lounge", noFamily)).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("no family");
    }
}
