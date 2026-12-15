package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The install and a member's nudge settling at the same time (STEP-9 2.4): the nudge's follow-up and the install's
 * are the same follow-up gated by the mark, so whichever comes first acts and the other does nothing, and no mark is
 * left for nobody to clear. Each interleaving is made by a gate in a spec callback that the code under test makes at
 * the exact point.
 */
class RampMarkRaceTest {

    private RampRig rig;
    private ResourceId lounge;
    private ResourceId kitchen;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
        kitchen = QueueHarness.room("kitchen");
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);
    }

    private RampSpec dusk() {
        return new RampSpec("dusk", "dusk-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false,
            Set.of(kitchen), List.of());
    }

    private static FakeCommandSpec.Builder nudge(String name) {
        return FakeCommandSpec.named(name).family(RampRig.LIGHTING);
    }

    private static RampEffect rebase() {
        return new RampEffect.Rebase(applied -> (Integer) applied);
    }

    @Test
    void aNudgeThatLandsBeforeTheRampShowsStillRebasesItAndTheRampIsNotLeftToCancelItselfOverridden() {
        AtomicBoolean landed = new AtomicBoolean();
        rig.h.enqueue("lounge", dusk());
        CommandId nudge = rig.h.enqueue("kitchen", nudge("bump").onRamp(family -> {
            if (!landed.getAndSet(true)) {
                rig.h.runNext("kitchen");
            }
            return rebase();
        }).build());

        rig.h.runNext("lounge");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(landed).isTrue();
        assertThat(rig.h.outcome(nudge)).isInstanceOf(Outcome.Succeeded.class);
        assertThat(view.plan().fromUnits()).as("the install's follow-up applied what the nudge left").isEqualTo(140.0);
        assertThat(view.marks()).isEmpty();
    }

    @Test
    void aNudgeThatLandsAfterTheRampShowsButBeforeTheInstallLooksAgainRebasesItOnceAndALateNudgeIsMarked() {
        AtomicBoolean joined = new AtomicBoolean();
        AtomicBoolean landed = new AtomicBoolean();
        FakeCommandSpec late = nudge("late").onRamp(family -> {
            if (!landed.getAndSet(true)) {
                // The install is looking again, with the ramp shown: the first nudge lands now, and its own
                // follow-up finds the mark the install made and acts first.
                rig.h.runNext("kitchen");
            }
            return rebase();
        }).build();
        AtomicReference<CommandId> lateCommand = new AtomicReference<>();
        rig.h.enqueue("lounge", dusk());
        CommandId first = rig.h.enqueue("kitchen", nudge("bump").onRamp(family -> {
            if (!joined.getAndSet(true)) {
                // The install has read the member's nudges; this one is accepted after that read.
                lateCommand.set(rig.h.enqueue("kitchen", late));
            }
            return rebase();
        }).build());

        rig.h.runNext("lounge");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(joined).isTrue();
        assertThat(rig.h.outcome(first)).isInstanceOf(Outcome.Succeeded.class);
        assertThat(view.plan().fromUnits()).isEqualTo(140.0);
        assertThat(view.marks()).as("the nudge accepted late is marked; the one that landed gave its mark back")
            .containsOnlyKeys(lateCommand.get());
        rig.h.runNext("kitchen");
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void aFollowUpThatThrowsIsLoggedAndTheNudgeStillSettles() {
        AtomicInteger asked = new AtomicInteger();
        rig.h.enqueue("lounge", dusk());
        CommandId nudge = rig.h.enqueue("kitchen", nudge("bump").onRamp(family -> {
            if (asked.incrementAndGet() > 2) {
                throw new IllegalStateException("the follow-up asks the spec, which fails");
            }
            return rebase();
        }).build());
        rig.h.runNext("lounge");

        rig.h.runNext("kitchen");

        assertThat(asked.get()).isGreaterThan(2);
        assertThat(rig.h.outcome(nudge)).isInstanceOf(Outcome.Succeeded.class);
    }

    @Test
    void aSettledNudgeIsForgottenOnceItsMarkCouldHaveExpired() {
        rig.h.enqueue("lounge", dusk());
        rig.h.enqueue("kitchen", nudge("first").onRamp(family -> rebase()).build());
        rig.h.runNext("lounge");
        rig.h.runNext("kitchen");
        rig.advance(java.time.Duration.ofMinutes(10));

        CommandId second = rig.h.enqueue("kitchen", nudge("second").onRamp(family -> rebase()).build());
        rig.h.runNext("kitchen");

        assertThat(rig.h.outcome(second)).isInstanceOf(Outcome.Succeeded.class);
    }

    @Test
    void aMarkIsGivenBackOnlyByTheRampThatHeldIt() {
        CommandId first = rig.h.enqueue("lounge", dusk());
        CommandId queued = rig.h.enqueue("kitchen", nudge("bump").onRamp(family -> rebase()).build());
        rig.h.runNext("lounge");
        assertThat(rig.ramp("lounge").orElseThrow().marks()).containsOnlyKeys(queued);

        rig.h.queues.ledger().clearRebase(lounge, new CommandId(new UUID(9, 9)), queued);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).as("another ramp's give-back").containsOnlyKeys(queued);

        rig.h.queues.ledger().clearRebase(lounge, first, queued);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void aNudgeDroppedWhileTheRampInstallsGivesItsMarkBackOnceItsQueueHasPublished() {
        AtomicBoolean installed = new AtomicBoolean();
        rig.h.enqueue("lounge", dusk());
        CommandId queued = rig.h.enqueue("kitchen", nudge("bump").onRamp(family -> rebase()).build());
        FakeCommandSpec cover = nudge("replace").covers(earlier -> true).desired(value -> {
            if (!installed.getAndSet(true)) {
                // The queue recomputes its desired state after it has settled the nudge and before it publishes:
                // the ramp installs now, and still sees the nudge queued in the published view.
                rig.h.runNext("lounge");
                assertThat(rig.ramp("lounge").orElseThrow().marks()).containsOnlyKeys(queued);
            }
            return value;
        }).build();

        rig.h.enqueue("kitchen", cover);

        assertThat(installed).isTrue();
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }
}
