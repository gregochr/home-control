package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The points of a ramp: their order against commands, their results, the end, and what the watch may do. */
class RampPointsTest {

    private static final Problem TIMEOUT = new Problem(ProblemType.DEVICE_TIMEOUT, "Timeout", "no answer", Map.of());

    private RampRig rig;
    private CommandId ramp;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge");
        ramp = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.pacer.next = view -> Optional.of(view.startTick());
    }

    private List<String> ran() {
        return rig.h.seen.stream().map(QueueHarness.Seen::command).toList();
    }

    @Test
    void aPointAcceptedAfterACommandRunsAfterIt() {
        rig.h.enqueue("lounge", FakeCommandSpec.named("volume").family("volume").build());

        rig.runner.wake();
        rig.h.runNext("lounge");
        rig.h.runNext("lounge");

        assertThat(ran()).containsExactly("ramp", "volume", "ramp-step");
    }

    @Test
    void aPointAcceptedBeforeACommandRunsBeforeIt() {
        rig.runner.wake();
        rig.h.enqueue("lounge", FakeCommandSpec.named("volume").family("volume").build());

        rig.h.runNext("lounge");
        rig.h.runNext("lounge");

        assertThat(ran()).containsExactly("ramp", "ramp-step", "volume");
    }

    @Test
    void noSecondPointIsIssuedWhileOneIsWaiting() {
        rig.runner.wake();
        rig.runner.wake();

        assertThat(rig.h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow().headWaitingSince()).isPresent();
        rig.h.runNext("lounge");
        assertThat(rig.h.runNext("lounge")).as("only one point was queued").isFalse();
        assertThat(rig.points).hasSize(1);
    }

    @Test
    void aFailedPointIsCountedAndTheNextOneThatLandsResetsTheCount() {
        rig.pointBehaviour = point -> new Outcome.Failed(TIMEOUT);
        rig.tick("lounge");

        assertThat(rig.ramp("lounge").orElseThrow().failures()).isEqualTo(1);
        assertThat(rig.h.state("lounge").ramp().failures()).isEqualTo(1);
        assertThat(rig.h.state("lounge").ramp().lastProblem().type()).isEqualTo(TIMEOUT.typeUri());
        assertThat(rig.ramp("lounge").orElseThrow().armed()).isFalse();

        rig.pointBehaviour = rig::landed;
        rig.tick("lounge");

        assertThat(rig.ramp("lounge").orElseThrow().failures()).isZero();
        assertThat(rig.ramp("lounge").orElseThrow().lastProblem()).isNull();
        assertThat(rig.ramp("lounge").orElseThrow().armed()).isTrue();
    }

    @Test
    void aSkippedPointIsNeitherAFailureNorALanding() {
        rig.pointBehaviour = point -> new Outcome.Succeeded(false, null);

        rig.tick("lounge");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.failures()).isZero();
        assertThat(view.armed()).isFalse();
        assertThat(view.pointInFlight()).isFalse();
    }

    @Test
    void aCarriedOnPointEndsThePendingTurnOn() {
        rig.h.queues.ledger().cancelRamp(QueueHarness.room("lounge"), CancelReason.DELETED, null, OptionalLong.empty());
        rig.onPending = true;
        rig.install("lounge", rig.spec("again", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        assertThat(rig.ramp("lounge").orElseThrow().onPending()).isTrue();
        rig.pointBehaviour = point -> new Outcome.Succeeded(false, new PointApplied(80, null, true, 0));

        rig.tick("lounge");

        assertThat(rig.ramp("lounge").orElseThrow().onPending()).isFalse();
    }

    @Test
    void theEndRetriesUntilTheGraceHasPassedAndThenFailsTheRampWithTheLastProblem() {
        rig.pacer.next = view -> Optional.empty();
        rig.pointBehaviour = point -> new Outcome.Failed(TIMEOUT);

        rig.advance(Duration.ofSeconds(61));
        while (rig.h.runNext("lounge")) {
            // runs the END the wake issued
        }
        assertThat(rig.h.queues.status(ramp).orElseThrow().terminal()).as("retried within the grace").isFalse();
        assertThat(rig.ramp("lounge").orElseThrow().phase()).isEqualTo(RampView.Phase.ENDING);

        rig.advance(Duration.ofSeconds(61));
        while (rig.h.runNext("lounge")) {
            // runs the END retried after the grace
        }

        Outcome outcome = rig.h.outcome(ramp);
        assertThat(outcome).isInstanceOf(Outcome.Failed.class);
        Problem problem = ((Outcome.Failed) outcome).problem();
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(problem.extensions()).containsEntry("failedStep", "ramp/end");
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
    }

    @Test
    void anEndThatNeverRanFailsWithAnInternalProblemNamingTheEnd() {
        Problem failed = Problems.endFailed(null);

        assertThat(failed.type()).isEqualTo(ProblemType.INTERNAL);
        assertThat(failed.extensions()).containsEntry("failedStep", "ramp/end");
        assertThat(Problems.endFailed(failed)).as("a step the point named is kept").isSameAs(failed);
    }

    @Test
    void aRampThatStartsWhereItEndsSucceedsAsANoop() {
        rig.h.queues.ledger().cancelRamp(QueueHarness.room("lounge"), CancelReason.DELETED, null, OptionalLong.empty());
        CommandId flat = rig.install("lounge", rig.spec("flat", RampRig.plan(RampRig.GLIDING, 50, 50, 1_000)));
        rig.pacer.next = view -> Optional.empty();

        rig.advance(Duration.ofSeconds(2));
        while (rig.h.runNext("lounge")) {
            // runs the END
        }

        assertThat(rig.h.outcome(flat)).isEqualTo(new Outcome.Succeeded(true, null));
    }

    @Test
    void aStepIsNotIssuedOnceTheEndIsTaken() {
        rig.pacer.next = view -> Optional.empty();
        rig.advance(Duration.ofSeconds(61));
        rig.h.runNext("lounge");

        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.END);
        assertThat(rig.h.queues.status(ramp).orElseThrow().terminal()).isTrue();
    }

    @Test
    void theWatchIsNotAskedBeforeTheFirstCallLandsOrDuringTheEnd() {
        rig.watch.watched = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);

        rig.h.report("lounge", Map.of("online", true));
        assertThat(rig.watch.reportsWatched).as("not armed yet").isEmpty();
        assertThat(rig.ramp("lounge")).isPresent();

        rig.pointBehaviour = point -> {
            if (point.kind() == RampPoint.Kind.END) {
                rig.h.report("lounge", Map.of("online", false));
            }
            return rig.landed(point);
        };
        rig.pacer.next = view -> Optional.empty();
        rig.advance(Duration.ofSeconds(61));
        rig.h.runNext("lounge");

        assertThat(rig.watch.reportsWatched).as("ending: not asked").isEmpty();
        assertThat(rig.h.outcome(ramp)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aReportWhileTheDeviceIsBeingPausedGoesToThePausingHookAndNotToTheWatch() {
        rig.tick("lounge");
        rig.watch.watched = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);
        Map<String, Object> report = Map.of("online", false);
        rig.pointBehaviour = point -> {
            if (point.kind() == RampPoint.Kind.END) {
                rig.h.queues.ledger().commitPausing(QueueHarness.room("lounge"), ramp);
                rig.h.report("lounge", report);
            }
            return rig.landed(point);
        };
        rig.pacer.next = view -> Optional.empty();
        rig.advance(Duration.ofSeconds(61));
        rig.h.runNext("lounge");

        assertThat(rig.watch.reportsPausing).containsExactly(report);
        assertThat(rig.watch.reportsWatched).as("a ramp past its commit point is not judged").isEmpty();
    }

    @Test
    void aPausingHookThatThrowsIsIgnoredAndTheRampStillEnds() {
        rig.tick("lounge");
        rig.watch.watchFailure = new IllegalStateException("broken");
        rig.pointBehaviour = point -> {
            if (point.kind() == RampPoint.Kind.END) {
                rig.h.queues.ledger().commitPausing(QueueHarness.room("lounge"), ramp);
                rig.h.report("lounge", Map.of("online", false));
            }
            return rig.landed(point);
        };
        rig.pacer.next = view -> Optional.empty();
        rig.advance(Duration.ofSeconds(61));
        rig.h.runNext("lounge");

        assertThat(rig.watch.reportsPausing).hasSize(1);
        assertThat(rig.h.outcome(ramp)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aCancelFromTheWatchEndsTheRampWithItsReasonOnceArmed() {
        rig.tick("lounge");
        rig.watch.watched = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);

        rig.h.report("lounge", Map.of("online", true));

        assertThat(rig.h.outcome(ramp)).isEqualTo(new Outcome.Cancelled(CancelReason.EXTERNAL_CHANGE, null));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
        assertThat(rig.runner.tracking()).isZero();
    }

    @Test
    void aRebaseFromTheWatchCarriesTheRampOnFromTheNewLevelAndSeenIsRemembered() {
        rig.tick("lounge");
        rig.watch.watched = new WatchResult.Rebase(150);
        rig.h.report("lounge", Map.of("online", true));

        RampView rebased = rig.ramp("lounge").orElseThrow();
        assertThat(rebased.plan().fromUnits()).isEqualTo(150.0);
        assertThat(rebased.endAt()).isAfterOrEqualTo(rebased.startAt());

        rig.watch.watched = WatchResult.OBSERVED;
        rig.h.report("lounge", Map.of("online", true));
        assertThat(rig.ramp("lounge").orElseThrow().observed()).isTrue();

        rig.watch.watched = WatchResult.NONE;
        rig.h.report("lounge", Map.of("online", true));
        assertThat(rig.ramp("lounge").orElseThrow().observed()).isTrue();
    }

    @Test
    void aWatchThatThrowsIsTakenToHaveSaidNothing() {
        rig.tick("lounge");
        rig.watch.watchFailure = new IllegalStateException("broken watch");

        rig.h.report("lounge", Map.of("online", true));

        assertThat(rig.ramp("lounge")).isPresent();
        assertThat(rig.h.state("lounge").reported()).isEqualTo(Map.of("online", true));
    }
}
