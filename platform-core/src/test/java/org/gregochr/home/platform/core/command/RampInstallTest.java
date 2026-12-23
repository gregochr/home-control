package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.RampState;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Where a ramp command becomes a ramp, and what turns it away: STEP-9 2.3, the install in {@code finish()}. */
class RampInstallTest {

    private RampRig rig;
    private ResourceId kitchen;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        kitchen = QueueHarness.room("kitchen");
    }

    private RampSpec dusk() {
        return rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000));
    }

    private static FakeCommandSpec nudge() {
        return FakeCommandSpec.named("nudge").family(RampRig.LIGHTING).build();
    }

    private long rampsStarted() {
        return rig.h.seen.stream().filter(seen -> "ramp".equals(seen.command())).count();
    }

    @Test
    void theRampStateIsPublishedWithTheInstallAndTheCommandStaysRunning() {
        CommandId id = rig.install("lounge", dusk());

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.id()).isEqualTo(id);
        assertThat(view.phase()).isEqualTo(RampView.Phase.SCHEDULED);
        assertThat(view.rampKey()).isEqualTo("dusk");
        assertThat(rig.h.state("lounge").ramp().state()).isEqualTo(RampState.Phase.SCHEDULED);
        assertThat(rig.h.queues.status(id).orElseThrow().terminal()).isFalse();
    }

    @Test
    void endAtIsNeverBeforeStartAtWhateverTheDuration() {
        for (long durationMs : new long[] {1, 500, 60_000, 86_400_000L}) {
            CommandId id = rig.install("lounge", rig.spec("k" + durationMs,
                RampRig.plan(RampRig.GLIDING, 80, 20, durationMs)));

            RampView view = rig.ramp("lounge").orElseThrow();
            assertThat(view.id()).isEqualTo(id);
            assertThat(view.endAt()).isAfterOrEqualTo(view.startAt());
            assertThat(view.state().endAt()).isAfterOrEqualTo(view.state().startAt());
            assertThat(Duration.ofMillis(durationMs)).isEqualTo(Duration.ofMillis(view.plan().durationMs()));
        }
    }

    @Test
    void aNewRampOnTheSameResourceReplacesTheInstalledOneWhenItInstalls() {
        CommandId first = rig.install("lounge", dusk());
        CommandId second = rig.h.enqueue("lounge", rig.spec("dawn", RampRig.plan(RampRig.GLIDING, 20, 80, 60_000)));

        assertThat(rig.ramp("lounge").orElseThrow().id()).as("the old ramp runs until the new one installs")
            .isEqualTo(first);
        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(first)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, second));
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(second);
        assertThat(rig.runner.tracking()).isEqualTo(1);
    }

    @Test
    void aRampThatOverlapsAnOlderRampOnAnotherResourceCancelsItOnceInstalled() {
        CommandId older = rig.install("kitchen", dusk());
        RampSpec wide = new RampSpec("wide", "wide-body",
            RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, Set.of(kitchen), List.of(kitchen));

        CommandId newer = rig.install("lounge", wide);

        assertThat(rig.h.outcome(older)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, newer));
        assertThat(rig.ramp("kitchen")).isEmpty();
        assertThat(rig.ramp("lounge").orElseThrow().base(kitchen)).isEqualTo(rig.ramp("lounge").orElseThrow()
            .sequence());
    }

    @Test
    void aRampWhoseOverlapIsAlreadyCoveredByANewerRampIsRefusedAsReplaced() {
        RampSpec wide = new RampSpec("wide", "wide-body",
            RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, Set.of(kitchen), List.of(kitchen));
        CommandId wideId = rig.h.enqueue("lounge", wide);
        CommandId newer = rig.install("kitchen", dusk());

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(wideId)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, newer));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.ramp("kitchen").orElseThrow().id()).isEqualTo(newer);
    }

    @Test
    void aRampStoppedBeforeItInstallsEndsAbandonedAndIsNotInstalled() {
        CommandId id = rig.h.enqueue("lounge", dusk());
        rig.runner.stop();

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aRampDeletedWhileQueuedNeverStartsAndIsSettledCancelledWhenReached() {
        CommandId id = rig.h.enqueue("lounge", dusk());

        RampCommands.Cancellation cancelled = RampCommands.cancel(rig.h.queues, QueueHarness.room("lounge"), "dusk");

        assertThat(cancelled).isInstanceOf(RampCommands.Cancellation.Cancelled.class);
        rig.h.runNext("lounge");
        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        assertThat(rampsStarted()).as("its starter never ran").isZero();
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aRampDeletedWhileItsStarterRunsIsNeverInstalled() {
        CommandId id = rig.h.enqueue("lounge", dusk());
        rig.h.behaviour = (command, context) -> {
            RampCommands.cancel(rig.h.queues, QueueHarness.room("lounge"), null);
            return new Outcome.Ongoing(new RampStart("dusk", "dusk-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000),
                context.clock().instant(), RampClock.startTick(context, context.clock().instant()), 80, false, false,
                Set.of(), List.of()));
        };

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
    }

    @Test
    void aCommandOfTheRampsFamilyAcceptedWhileTheRampIsQueuedCancelsItAsOverridden() {
        CommandId ramp = rig.h.enqueue("lounge", dusk());
        CommandId by = rig.h.enqueue("lounge", nudge());

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(ramp)).isEqualTo(new Outcome.Cancelled(CancelReason.OVERRIDDEN, by));
        assertThat(rampsStarted()).isZero();
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aCommandOfAnotherFamilyLeavesTheRampAlone() {
        CommandId ramp = rig.install("lounge", dusk());

        rig.h.enqueue("lounge", FakeCommandSpec.named("volume").family("volume").build());

        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(ramp);
        assertThat(rig.h.queues.status(ramp).orElseThrow().terminal()).isFalse();
    }

    @Test
    void aCommandThatSupersedesAQueuedRampRemovesItFromThePendingRamps() {
        CommandId ramp = rig.h.enqueue("lounge", dusk());
        CommandId off = rig.h.enqueue("lounge", TestSpecs.off());

        assertThat(rig.h.outcome(ramp)).isInstanceOf(Outcome.Superseded.class);
        rig.h.runNext("lounge");
        assertThat(rig.h.outcome(off)).isInstanceOf(Outcome.Succeeded.class);
        assertThat(RampCommands.cancel(rig.h.queues, QueueHarness.room("lounge"), null))
            .isInstanceOf(RampCommands.Cancellation.NoRamp.class);
    }

    @Test
    void theSameKeyAndBodyIsTheSameCommandWhileQueuedAndWhileInstalled() {
        CommandId first = rig.h.enqueue("lounge", dusk());
        CommandId again = rig.h.enqueue("lounge", dusk());
        assertThat(again).isEqualTo(first);

        rig.h.runNext("lounge");
        assertThat(rig.h.enqueue("lounge", dusk())).isEqualTo(first);
        assertThat(rig.h.enqueue("lounge", new RampSpec("dusk", "other-body",
            RampRig.plan(RampRig.GLIDING, 80, 30, 60_000), false, Set.of(), List.of())))
            .as("the same key with a different body is a new ramp").isNotEqualTo(first);
    }

    @Test
    void aStarterThatDoesNotBeginARampIsSettledAsAnyCommand() {
        rig.h.behaviour = (command, context) -> new Outcome.Failed(Problems.internal());
        CommandId id = rig.h.enqueue("lounge", dusk());

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Failed.class);
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(RampCommands.cancel(rig.h.queues, QueueHarness.room("lounge"), null))
            .isInstanceOf(RampCommands.Cancellation.NoRamp.class);
    }

    @Test
    void aRampIsAcceptedFromTheMomentItIsQueuedUntilItIsGone() {
        rig.h.enqueue("lounge", nudge());
        rig.h.enqueue("lounge", dusk());

        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.queues.ledger().reads(QueueHarness.room("lounge")).rampAccepted()).isTrue();
        assertThat(rig.h.queues.ledger().reads(kitchen).rampAccepted()).isFalse();
        rig.h.runNext("lounge");
        rig.h.runNext("lounge");
        assertThat(rig.h.queues.ledger().reads(QueueHarness.room("lounge")).rampAccepted()).isTrue();
    }

    @Test
    void aRampStillResolvingIsAcceptedAndOtherCommandsAreNot() {
        rig.h.enqueue("kitchen", nudge());
        assertThat(rig.h.queues.ledger().reads(kitchen).rampAccepted()).isFalse();
        rig.h.runNext("kitchen");
        rig.h.enqueue("lounge", dusk());
        AtomicBoolean during = new AtomicBoolean();
        rig.rampExecutor = (command, context) -> {
            during.set(rig.h.queues.ledger().reads(QueueHarness.room("lounge")).rampAccepted());
            return new Outcome.Succeeded(true, null);
        };

        rig.h.runNext("lounge");

        assertThat(during).isTrue();
        assertThat(rig.h.queues.ledger().reads(QueueHarness.room("lounge")).rampAccepted()).isFalse();
    }
}
