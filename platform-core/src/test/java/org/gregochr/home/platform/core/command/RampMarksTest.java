package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The marks of nudges on a ramp's members: made when a nudge runs or when the ramp installs, and always given back. */
class RampMarksTest {

    private RampRig rig;
    private ResourceId lounge;
    private ResourceId kitchen;
    private ResourceId bedroom;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen", "bedroom");
        lounge = QueueHarness.room("lounge");
        kitchen = QueueHarness.room("kitchen");
        bedroom = QueueHarness.room("bedroom");
    }

    private static FakeCommandSpec bump() {
        return FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Rebase(applied -> (Integer) applied)).build();
    }

    private RampSpec wide(String key) {
        return new RampSpec(key, key + "-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false,
            Set.of(kitchen, bedroom), List.of());
    }

    @Test
    void aNudgeAcceptedWhileTheRampResolvesIsMarkedAtInstallAndRebasesTheRampWhenItLands() {
        rig.h.enqueue("lounge", wide("wide"));
        CommandId nudge = rig.h.enqueue("kitchen", bump());
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);

        rig.h.runNext("lounge");

        assertThat(rig.ramp("lounge").orElseThrow().marks()).containsOnlyKeys(nudge);
        rig.h.runNext("kitchen");
        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.marks()).isEmpty();
        assertThat(view.plan().fromUnits()).isEqualTo(140.0);
    }

    @Test
    void aNudgeThatAppliedBeforeTheRampInstalledRaisesItsMembersBaseToItsOwnSequence() {
        rig.h.enqueue("lounge", wide("wide"));
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);
        CommandId nudge = rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");

        rig.h.runNext("lounge");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.base(kitchen)).isEqualTo(rig.h.queues.sequenceOf(nudge).orElseThrow());
        assertThat(view.base(kitchen)).isGreaterThan(view.sequence());
        assertThat(view.base(bedroom)).as("another member keeps the ramp's own").isEqualTo(view.sequence());
        assertThat(view.marks()).isEmpty();
    }

    @Test
    void aNudgeOnOneMemberRaisesThatMembersBaseOnly() {
        rig.install("lounge", wide("wide"));
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);

        CommandId nudge = rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.base(kitchen)).isEqualTo(rig.h.queues.sequenceOf(nudge).orElseThrow());
        assertThat(view.base(bedroom)).isEqualTo(view.sequence());
    }

    @Test
    void twoNudgesOnOneMemberKeepSeparateMarksWhileEachRuns() {
        rig.install("lounge", wide("wide"));
        AtomicReference<Set<CommandId>> whileRunning = new AtomicReference<>();
        rig.other = (command, context) -> {
            whileRunning.set(rig.ramp("lounge").orElseThrow().marks().keySet());
            return new Outcome.Succeeded(false, 140);
        };
        CommandId first = rig.h.enqueue("kitchen", bump());
        CommandId second = rig.h.enqueue("kitchen", FakeCommandSpec.named("bump2").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Rebase(applied -> (Integer) applied)).build());

        rig.h.runNext("kitchen");
        assertThat(whileRunning.get()).as("only the one that runs is marked").containsExactly(first);
        rig.h.runNext("kitchen");
        assertThat(whileRunning.get()).containsExactly(second);

        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void aNudgeThatIsDroppedStaleGivesItsInstallMarkBack() {
        rig.h.enqueue("lounge", wide("wide"));
        CommandId nudge = rig.h.enqueue("kitchen", FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .staleAfter(Duration.ofSeconds(5))
            .onRamp(family -> new RampEffect.Rebase(applied -> (Integer) applied)).build());
        rig.h.runNext("lounge");
        assertThat(rig.ramp("lounge").orElseThrow().marks()).containsOnlyKeys(nudge);
        rig.advance(Duration.ofSeconds(6));

        rig.h.runNext("kitchen");

        assertThat(rig.h.outcome(nudge)).isInstanceOf(Outcome.DroppedStale.class);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void aNudgeThatIsSupersededGivesItsInstallMarkBack() {
        rig.h.enqueue("lounge", wide("wide"));
        CommandId older = rig.h.enqueue("kitchen", FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Rebase(applied -> (Integer) applied)).build());
        rig.h.runNext("lounge");
        assertThat(rig.ramp("lounge").orElseThrow().marks()).containsOnlyKeys(older);

        rig.h.enqueue("kitchen", FakeCommandSpec.named("replace").family(RampRig.LIGHTING)
            .covers(earlier -> true).build());

        assertThat(rig.h.outcome(older)).isInstanceOf(Outcome.Superseded.class);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void aNudgeThatFailsOrIsAbandonedAtShutdownGivesItsMarkBack() {
        rig.install("lounge", wide("wide"));
        rig.other = (command, context) -> new Outcome.Failed(Problems.internal());
        rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();

        CommandId queued = new CommandId(new java.util.UUID(3, 3));
        rig.h.queues.ledger().markRebase(lounge, rig.ramp("lounge").orElseThrow().id(), kitchen, queued);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).containsKey(queued);
    }
}
