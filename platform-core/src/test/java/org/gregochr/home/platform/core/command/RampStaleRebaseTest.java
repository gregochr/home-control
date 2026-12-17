package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Follow-ups that reach a ramp late (STEP-9 2.4): an older nudge's must never roll the ramp back past a newer one's,
 * and the install's second look and a nudge's own follow-up are one follow-up, so only the first acts. Each
 * interleaving is forced by a gate in a spec callback or the ticker, at the exact point the code under test reaches.
 */
class RampStaleRebaseTest {

    private RampRig rig;
    private ResourceId kitchen;
    private ResourceId bedroom;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen", "bedroom");
        kitchen = QueueHarness.room("kitchen");
        bedroom = QueueHarness.room("bedroom");
    }

    private RampSpec dusk(Set<ResourceId> members) {
        return new RampSpec("dusk", "dusk-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, members,
            List.of());
    }

    private static FakeCommandSpec.Builder nudge(String name) {
        return FakeCommandSpec.named(name).family(RampRig.LIGHTING);
    }

    private static RampEffect rebase() {
        return new RampEffect.Rebase(applied -> (Integer) applied);
    }

    /**
     * An old nudge settles before the ramp shows; a newer one lands once it shows and rebases the ramp; the install's
     * second look then finds the old one gone, and its follow-up must leave the newer level alone.
     */
    private void anOlderNudgeFollowedUpLateNeverRollsTheRampBack(String oldRoom) {
        AtomicBoolean joined = new AtomicBoolean();
        AtomicBoolean landed = new AtomicBoolean();
        AtomicInteger asked = new AtomicInteger();
        rig.other = (command, context) ->
            new Outcome.Succeeded(false, command.spec().name().equals("old") ? 100 : 120);
        rig.h.enqueue("lounge", dusk(Set.of(kitchen, bedroom)));
        rig.h.enqueue(oldRoom, nudge("old").onRamp(family -> {
            if (!joined.getAndSet(true)) {
                // The install has read this member's nudges: the old one lands before the ramp shows.
                rig.h.runNext(oldRoom);
            }
            return rebase();
        }).build());
        rig.h.enqueue("kitchen", nudge("new").onRamp(family -> rebase()).build());
        // Not a rebase for the install's first read (the members are read in no fixed order), a rebase when it looks
        // again with the ramp shown, and then the newer nudge lands.
        CommandId late = rig.h.enqueue("kitchen", nudge("late").onRamp(family -> {
            if (asked.incrementAndGet() == 1) {
                return RampEffect.NONE;
            }
            if (!landed.getAndSet(true)) {
                rig.h.runNext("kitchen");
            }
            return rebase();
        }).build());

        rig.h.runNext("lounge");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(landed).isTrue();
        assertThat(view.plan().fromUnits()).as("the newer level stands; the older follow-up did not roll it back")
            .isEqualTo(120.0);
        assertThat(view.marks()).containsOnlyKeys(late);
        rig.h.runNext("kitchen");
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(120.0);
    }

    @Test
    void anOlderNudgeOnTheSameMemberFollowedUpLateNeverRollsTheRampBack() {
        anOlderNudgeFollowedUpLateNeverRollsTheRampBack("kitchen");
    }

    @Test
    void anOlderNudgeOnAnotherMemberFollowedUpLateNeverRollsTheRampBack() {
        anOlderNudgeFollowedUpLateNeverRollsTheRampBack("bedroom");
    }

    @Test
    void aNudgeAcceptedEarlierThatAppliesLastOnTheRampsOwnRoomMovesTheRamp() {
        rig.other = (command, context) ->
            new Outcome.Succeeded(false, command.spec().name().equals("own") ? 120 : 100);
        rig.install("lounge", dusk(Set.of(kitchen)));
        rig.h.enqueue("lounge", nudge("own").onRamp(family -> rebase()).build());
        rig.h.enqueue("kitchen", nudge("member").onRamp(family -> rebase()).build());

        rig.h.runNext("kitchen");
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(100.0);
        rig.h.runNext("lounge");

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits())
            .as("the nudge accepted first reached its device last, so the ramp carries on from it").isEqualTo(120.0);
    }

    @Test
    void aNudgeAcceptedEarlierThatAppliesLastOnAnotherMemberMovesTheRamp() {
        rig.other = (command, context) ->
            new Outcome.Succeeded(false, command.spec().name().equals("earlier") ? 120 : 100);
        rig.install("lounge", dusk(Set.of(kitchen, bedroom)));
        rig.h.enqueue("kitchen", nudge("earlier").onRamp(family -> rebase()).build());
        rig.h.enqueue("bedroom", nudge("later").onRamp(family -> rebase()).build());

        rig.h.runNext("bedroom");
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(100.0);
        rig.h.runNext("kitchen");

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(120.0);
    }

    @Test
    void theInstallsSecondLookRebasesFirstAndTheNudgesOwnLateFollowUpDoesNothing() {
        AtomicBoolean joined = new AtomicBoolean();
        AtomicBoolean started = new AtomicBoolean();
        AtomicBoolean armed = new AtomicBoolean();
        AtomicReference<Thread> parkedThread = new AtomicReference<>();
        AtomicReference<CompletableFuture<Void>> landing = new AtomicReference<>();
        CompletableFuture<Void> parked = new CompletableFuture<>();
        CompletableFuture<Void> release = new CompletableFuture<>();
        rig.other = (command, context) -> {
            armed.set(true);
            return new Outcome.Succeeded(false, 100);
        };
        FakeCommandSpec late = nudge("late").onRamp(family -> {
            if (!started.getAndSet(true)) {
                // The install looks again, with the ramp shown: the nudge lands on another thread, and its own
                // follow-up waits at the point where it asks what the nudge applied.
                landing.set(CompletableFuture.runAsync(() -> {
                    parkedThread.set(Thread.currentThread());
                    rig.h.runNext("kitchen");
                }));
                Bounded.result(parked);
            }
            return rebase();
        }).build();
        rig.h.enqueue("lounge", dusk(Set.of(kitchen)));
        CommandId first = rig.h.enqueue("kitchen", nudge("first").onRamp(family -> {
            if (!joined.getAndSet(true)) {
                rig.h.enqueue("kitchen", late);
            } else if (armed.get() && Thread.currentThread() == parkedThread.get()) {
                parked.complete(null);
                Bounded.result(release);
            }
            return rebase();
        }).build());

        rig.h.runNext("lounge");

        RampView afterInstall = rig.ramp("lounge").orElseThrow();
        assertThat(afterInstall.plan().fromUnits()).as("the install's follow-up acted first").isEqualTo(100.0);
        assertThat(afterInstall.marks()).doesNotContainKey(first);
        rig.advance(Duration.ofSeconds(1));
        release.complete(null);
        Bounded.result(landing.get());

        RampView afterFollowUp = rig.ramp("lounge").orElseThrow();
        assertThat(afterFollowUp.plan().durationMs()).as("the nudge's own follow-up did not rebase again")
            .isEqualTo(afterInstall.plan().durationMs());
        assertThat(afterFollowUp.plan().fromUnits()).isEqualTo(100.0);
    }

    @Test
    void aNudgeThatSettlesAfterTheLateMarkWasReadButBeforeItWasPlacedIsRescuedBySecondLook() {
        AtomicBoolean joined = new AtomicBoolean();
        AtomicBoolean fired = new AtomicBoolean();
        AtomicReference<CompletableFuture<Void>> landing = new AtomicReference<>();
        CompletableFuture<Void> started = new CompletableFuture<>();
        CompletableFuture<Void> release = new CompletableFuture<>();
        ManualTicker ticks = new ManualTicker();
        rig.other = (command, context) -> {
            if (command.spec().name().equals("late")) {
                started.complete(null);
                Bounded.result(release);
                return new Outcome.Succeeded(false, 130);
            }
            return new Outcome.Succeeded(false, 100);
        };
        rig.h.clock.tickWith(() -> {
            if (started.isDone() && !fired.get() && inMarkRebase()) {
                // The ramp's queue has read the late nudge as still running and is about to place its mark: the
                // nudge settles now, and its own follow-up finds no mark to act on.
                fired.set(true);
                release.complete(null);
                Bounded.result(landing.get());
            }
            return ticks.getAsLong();
        });
        FakeCommandSpec late = nudge("late").onRamp(family -> rebase()).build();
        rig.h.enqueue("lounge", dusk(Set.of(kitchen)));
        rig.h.enqueue("kitchen", nudge("first").onRamp(family -> {
            if (!joined.getAndSet(true)) {
                // The install has read the member's nudges; this one lands, and a late one is accepted and starts
                // (so no ramp is there to mark it) and stays running.
                rig.h.runNext("kitchen");
                rig.h.enqueue("kitchen", late);
                landing.set(CompletableFuture.runAsync(() -> rig.h.runNext("kitchen")));
                Bounded.result(started);
            }
            return rebase();
        }).build());

        rig.h.runNext("lounge");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(fired).isTrue();
        assertThat(view.plan().fromUnits()).as("the second look applied what the late nudge left").isEqualTo(130.0);
        assertThat(view.marks()).isEmpty();
    }

    /** A nudge on the kitchen whose follow-up, once the nudge has settled, parks on one thread until released. */
    private final class ParkedFollowUp {
        private final AtomicBoolean armed = new AtomicBoolean();
        private final AtomicReference<Thread> thread = new AtomicReference<>();
        private final CompletableFuture<Void> parked = new CompletableFuture<>();
        private final CompletableFuture<Void> release = new CompletableFuture<>();
        private CompletableFuture<Void> landing;

        FakeCommandSpec spec(String name) {
            return nudge(name).onRamp(family -> {
                if (armed.get() && Thread.currentThread() == thread.get()) {
                    parked.complete(null);
                    Bounded.result(release);
                }
                return rebase();
            }).build();
        }

        void settled() {
            armed.set(true);
        }

        /** Runs the kitchen's next command on another thread and returns once its follow-up is parked. */
        void land() {
            landing = CompletableFuture.runAsync(() -> {
                thread.set(Thread.currentThread());
                rig.h.runNext("kitchen");
            });
            Bounded.result(parked);
        }

        void finish() {
            release.complete(null);
            Bounded.result(landing);
        }
    }

    @Test
    void aSettledEntryPrunedBetweenTheDecisionAndTheRebaseDoesNotLetAnOlderNudgeRollTheRampBack() {
        ManualTicker ticks = new ManualTicker();
        rig.h.clock.tickWith(ticks);
        ParkedFollowUp older = new ParkedFollowUp();
        rig.other = (command, context) -> {
            if (command.spec().name().equals("older")) {
                older.settled();
                return new Outcome.Succeeded(false, 100);
            }
            return new Outcome.Succeeded(false, 120);
        };
        rig.install("lounge", new RampSpec("dusk", "dusk-body",
            RampRig.plan(RampRig.GLIDING, 80, 20, 3_600_000), false, Set.of(kitchen), List.of()));
        CommandId olderId = rig.h.enqueue("kitchen", older.spec("older"));
        rig.h.enqueue("kitchen", nudge("newer").onRamp(family -> rebase()).build());
        older.land();

        ticks.advance(Duration.ofMinutes(20));
        rig.h.runNext("kitchen");

        assertThat(rig.h.queues.rampLink().settledNudge(olderId)).as("pruned while its follow-up waits").isEmpty();
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(120.0);
        older.finish();

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).as("the stamp travelled with the call")
            .isEqualTo(120.0);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void aReportRebaseIsOrderedWithNudgesSoALateFollowUpCannotMoveTheRampBackPastIt() {
        ParkedFollowUp nudged = new ParkedFollowUp();
        rig.other = (command, context) -> {
            nudged.settled();
            return new Outcome.Succeeded(false, 100);
        };
        rig.install("lounge", dusk(Set.of(kitchen, bedroom)));
        rig.pacer.next = view -> java.util.Optional.of(view.startTick());
        rig.tick("lounge");
        rig.h.enqueue("kitchen", nudged.spec("bump"));
        nudged.land();

        rig.watch.watched = new WatchResult.Rebase(150);
        rig.h.report("bedroom", java.util.Map.of("online", true));
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(150.0);
        nudged.finish();

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).as("the report's level stands")
            .isEqualTo(150.0);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    private static boolean inMarkRebase() {
        return Arrays.stream(Thread.currentThread().getStackTrace())
            .anyMatch(frame -> frame.getMethodName().equals("markRebase")
                && frame.getClassName().endsWith("RampReactions"));
    }

    @Test
    void aSettledNudgeIsForgottenOnceItsMarkCouldHaveExpired() {
        RampLink link = rig.h.queues.rampLink();
        rig.other = (command, context) -> new Outcome.Succeeded(false, 100);
        rig.h.enqueue("lounge", dusk(Set.of(kitchen)));
        CommandId first = rig.h.enqueue("kitchen", nudge("first").onRamp(family -> rebase()).build());
        rig.h.runNext("lounge");
        rig.h.runNext("kitchen");
        assertThat(link.settledNudge(first)).as("kept while its mark could still be owed").isPresent();
        rig.advance(Duration.ofMinutes(10));

        CommandId second = rig.h.enqueue("kitchen", nudge("second").onRamp(family -> rebase()).build());
        rig.h.runNext("kitchen");

        assertThat(link.settledNudge(first)).as("dropped once older than the liveness limit").isEmpty();
        assertThat(link.settledNudge(second)).isPresent();
    }
}
