package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.upnp.link.Lane.Event;
import org.junit.jupiter.api.Test;

class LaneTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final String OTHER = "uuid:FAKE-SID-2";

    /** Records what a lane's sink was told, and can be told to throw. */
    private static final class Recorder implements Lane.Sink {
        private final List<Long> applied = new ArrayList<>();
        private int gaps;
        private Consumer<Event> onApply = event -> { };
        private boolean gapThrows;

        @Override
        public void apply(Event event) {
            applied.add(event.seq());
            onApply.accept(event);
        }

        @Override
        public void gap() {
            gaps++;
            if (gapThrows) {
                throw new IllegalStateException("gap failed");
            }
        }
    }

    /** Collects the tasks it is given, to run when a test says. */
    private static final class Queued implements Executor {
        private final List<Runnable> tasks = new ArrayList<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                tasks.remove(0).run();
            }
        }
    }

    private final Recorder sink = new Recorder();

    private static Event event(String sid, long seq) {
        return new Event(sid, seq, "<e:propertyset/>");
    }

    private Lane direct(int capacity, boolean paused) {
        return new Lane(capacity, Runnable::run, sink, paused);
    }

    @Test
    void eventsAreAppliedInArrivalOrder() {
        Lane lane = direct(16, false);
        lane.offer(event(SID, 0));
        lane.offer(event(SID, 1));
        lane.offer(event(SID, 2));
        assertThat(sink.applied).containsExactly(0L, 1L, 2L);
        assertThat(sink.gaps).isZero();
        assertThat(lane.size()).isZero();
    }

    @Test
    void aDuplicateIsDroppedWithNoGap() {
        Lane lane = direct(16, false);
        lane.offer(event(SID, 0));
        lane.offer(event(SID, 0));
        assertThat(sink.applied).containsExactly(0L);
        assertThat(sink.gaps).isZero();
    }

    @Test
    void aSkippedEventIsAGapAndItsContentIsNotApplied() {
        Lane lane = direct(16, false);
        lane.offer(event(SID, 0));
        lane.offer(event(SID, 5));
        assertThat(sink.applied).containsExactly(0L);
        assertThat(sink.gaps).isEqualTo(1);
    }

    @Test
    void aPausedLaneHoldsEventsUntilItIsResolved() {
        Lane lane = direct(16, true);
        lane.offer(event(SID, 0));
        lane.offer(event(SID, 1));
        assertThat(sink.applied).isEmpty();
        assertThat(lane.size()).isEqualTo(2);
        lane.resolve(SID);
        assertThat(sink.applied).containsExactly(0L, 1L);
        assertThat(sink.gaps).isZero();
    }

    @Test
    void resolvingDiscardsHeldEventsOfAnotherSidAsAGap() {
        Lane lane = direct(16, true);
        lane.offer(event(OTHER, 0));
        lane.offer(event(SID, 0));
        lane.resolve(SID);
        assertThat(sink.applied).containsExactly(0L);
        assertThat(sink.gaps).isEqualTo(1);
    }

    @Test
    void resolvingWithNothingHeldIsQuiet() {
        Lane lane = direct(16, true);
        lane.resolve(SID);
        assertThat(sink.applied).isEmpty();
        assertThat(sink.gaps).isZero();
        lane.offer(event(SID, 0));
        assertThat(sink.applied).containsExactly(0L);
    }

    @Test
    void anOverflowDiscardsTheEventAsAGap() {
        Lane lane = direct(2, true);
        lane.offer(event(SID, 0));
        lane.offer(event(SID, 1));
        assertThat(sink.gaps).isZero();
        lane.offer(event(SID, 2));
        assertThat(sink.gaps).isEqualTo(1);
        assertThat(lane.size()).isEqualTo(2);
        lane.resolve(SID);
        assertThat(sink.applied).containsExactly(0L, 1L);
    }

    @Test
    void aFailedSubscribeDiscardsHeldEventsAsAGapAndAnEmptyOneDoesNot() {
        Lane lane = direct(16, true);
        lane.discard();
        assertThat(sink.gaps).isZero();
        lane.offer(event(SID, 0));
        lane.discard();
        assertThat(sink.gaps).isEqualTo(1);
        assertThat(lane.size()).isZero();
    }

    @Test
    void adoptingANewSidClearsTheQueueAndStartsANewSequence() {
        Lane lane = direct(16, false);
        lane.offer(event(SID, 0));
        lane.offer(event(SID, 1));
        lane.adopt(OTHER);
        lane.offer(event(OTHER, 0));
        assertThat(sink.applied).containsExactly(0L, 1L, 0L);
        assertThat(sink.gaps).isZero();
    }

    @Test
    void aLateEventOfTheOldSidNeverMovesTheNewSidsSequence() {
        Lane lane = direct(16, true);
        lane.resolve(SID);
        lane.offer(event(SID, 0));
        lane.adopt(OTHER);
        lane.offer(event(SID, 57));
        lane.offer(event(OTHER, 0));
        lane.offer(event(OTHER, 1));
        assertThat(sink.applied).containsExactly(0L, 0L, 1L);
        assertThat(sink.gaps).isZero();
    }

    @Test
    void heldEventsOfTheAdoptedSidAreQueuedInOrderAndTheOthersAreDiscarded() {
        Lane lane = direct(16, true);
        lane.resolve(SID);
        lane.hold(event(OTHER, 0));
        lane.hold(event("uuid:FAKE-SID-3", 0));
        lane.hold(event(OTHER, 1));
        assertThat(lane.adopt(OTHER)).isTrue();
        assertThat(sink.applied).isEmpty();
        lane.resume();
        assertThat(sink.applied).containsExactly(0L, 1L);
        assertThat(sink.gaps).isZero();
    }

    @Test
    void heldEventsAreLetGoWhenTheRenewalKeepsTheSidOrTheLaneCloses() {
        Lane lane = direct(16, true);
        lane.resolve(SID);
        lane.hold(event(OTHER, 0));
        lane.releaseHeld();
        assertThat(lane.adopt(OTHER)).isFalse();
        lane.resume();
        assertThat(sink.applied).isEmpty();
        lane.hold(event("uuid:FAKE-SID-3", 0));
        lane.close();
        lane.hold(event("uuid:FAKE-SID-3", 1));
        assertThat(lane.adopt("uuid:FAKE-SID-3")).isFalse();
        lane.resume();
        assertThat(sink.applied).isEmpty();
    }

    @Test
    void adoptingQueuesOnlyTheEventsOfTheAdoptedSidAndForgetsTheOthersForGood() {
        Queued executor = new Queued();
        Lane lane = new Lane(16, executor, sink, false);
        lane.resolve(SID);
        lane.hold(event(OTHER, 0));
        lane.hold(event("uuid:FAKE-SID-3", 0));
        lane.hold(event(OTHER, 1));
        assertThat(lane.adopt(OTHER)).isTrue();
        assertThat(lane.size()).isEqualTo(2);
        // The event held for the third SID went with the others: a later renewal finds nothing held.
        assertThat(lane.adopt("uuid:FAKE-SID-3")).isFalse();
        assertThat(lane.size()).isZero();
    }

    @Test
    void resumingWithNothingQueuedStartsNothing() {
        Queued executor = new Queued();
        Lane lane = new Lane(16, executor, sink, false);
        lane.resume();
        assertThat(executor.tasks).isEmpty();
        lane.offer(event(SID, 0));
        lane.resume();
        assertThat(executor.tasks).hasSize(1);
    }

    @Test
    void tooManyHeldEventsOverflowAndAreNotKept() {
        Lane lane = direct(2, true);
        lane.resolve(SID);
        assertThat(lane.hold(event(OTHER, 0))).isFalse();
        assertThat(lane.hold(event(OTHER, 1))).isFalse();
        assertThat(lane.hold(event(OTHER, 2))).as("the third overflows").isTrue();
        assertThat(sink.gaps).as("the caller signals the gap outside its lock").isZero();
        assertThat(lane.adopt(OTHER)).isTrue();
        assertThat(lane.size()).isEqualTo(2);
    }

    @Test
    void holdingOnAClosedLaneKeepsNothingAndIsNoOverflow() {
        Lane lane = direct(1, true);
        lane.resolve(SID);
        lane.close();
        assertThat(lane.hold(event(OTHER, 0))).isFalse();
        assertThat(lane.hold(event(OTHER, 1))).isFalse();
        assertThat(lane.adopt(OTHER)).isFalse();
    }

    @Test
    void askingForAGapReachesTheSink() {
        Lane lane = direct(2, true);
        lane.gap();
        assertThat(sink.gaps).isEqualTo(1);
    }

    @Test
    void adoptingDropsWhatWasQueued() {
        Lane lane = direct(16, true);
        lane.offer(event(SID, 0));
        lane.adopt(OTHER);
        assertThat(lane.size()).isZero();
    }

    @Test
    void aClosedLaneIgnoresEventsAndDropsWhatWasQueued() {
        Lane lane = direct(16, true);
        lane.offer(event(SID, 0));
        lane.close();
        assertThat(lane.size()).isZero();
        lane.offer(event(SID, 1));
        lane.resolve(SID);
        assertThat(sink.applied).isEmpty();
        assertThat(sink.gaps).isZero();
    }

    @Test
    void aClosedLaneStopsDrainingWhatIsAlreadyScheduled() {
        Queued executor = new Queued();
        Lane lane = new Lane(16, executor, sink, false);
        lane.offer(event(SID, 0));
        lane.close();
        executor.runAll();
        assertThat(sink.applied).isEmpty();
    }

    @Test
    void aBurstSchedulesOneDrainAndRunsEverythingInOrder() {
        Queued executor = new Queued();
        Lane lane = new Lane(16, executor, sink, false);
        for (long seq = 0; seq < 5; seq++) {
            lane.offer(event(SID, seq));
        }
        assertThat(executor.tasks).hasSize(1);
        assertThat(sink.applied).isEmpty();
        executor.runAll();
        assertThat(sink.applied).containsExactly(0L, 1L, 2L, 3L, 4L);
    }

    @Test
    void anEventOfferedWhileDrainingIsProcessedByTheSameDrain() {
        Queued executor = new Queued();
        Lane lane = new Lane(16, executor, sink, false);
        sink.onApply = event -> {
            if (event.seq() == 0) {
                lane.offer(event(SID, 1));
            }
        };
        lane.offer(event(SID, 0));
        executor.runAll();
        assertThat(sink.applied).containsExactly(0L, 1L);
        assertThat(executor.tasks).isEmpty();
    }

    @Test
    void aLaterOfferSchedulesANewDrainOnceTheLastOneEnded() {
        Queued executor = new Queued();
        Lane lane = new Lane(16, executor, sink, false);
        lane.offer(event(SID, 0));
        executor.runAll();
        lane.offer(event(SID, 1));
        assertThat(executor.tasks).hasSize(1);
        executor.runAll();
        assertThat(sink.applied).containsExactly(0L, 1L);
    }

    @Test
    void aSinkThatThrowsIsLoggedByClassAndAFullReadIsRequested() {
        Lane lane = direct(16, false);
        sink.onApply = event -> {
            throw new IllegalArgumentException("body detail");
        };
        try (LogCapture log = new LogCapture(Lane.class)) {
            lane.offer(event(SID, 0));
            assertThat(log.messages()).containsExactly("An event failed to process: IllegalArgumentException");
            assertThat(log.everything()).noneMatch(line -> line.contains("body detail"));
        }
        assertThat(sink.gaps).isEqualTo(1);
        sink.onApply = event -> { };
        lane.offer(event(SID, 1));
        assertThat(sink.applied).containsExactly(0L, 1L);
    }

    @Test
    void aGapRequestThatThrowsIsLoggedAndDoesNotEscape() {
        Lane lane = direct(1, true);
        sink.gapThrows = true;
        lane.offer(event(SID, 0));
        try (LogCapture log = new LogCapture(Lane.class)) {
            lane.offer(event(SID, 1));
            assertThat(log.messages()).containsExactly("A full read could not be requested: IllegalStateException");
        }
    }

    @Test
    void anEventNeverPrintsItsBodyOrSid() {
        Event event = new Event(SID, 7, "secret body");
        assertThat(event.toString()).doesNotContain("secret").doesNotContain(SID).contains("seq=7");
    }

    @Test
    void eventsHeldOverARenewalAreTakenAsReceivedWhenTheNewSubscriptionIsAdopted() {
        List<Long> stamps = new ArrayList<>();
        AtomicLong losses = new AtomicLong(1);
        Lane lane = new Lane(16, Runnable::run, new Lane.Sink() {
            @Override
            public Event received(Event event) {
                return new Event(event.sid(), event.seq(), event.body(), losses.get());
            }

            @Override
            public void apply(Event event) {
                stamps.add(event.losses());
            }

            @Override
            public void gap() {
            }
        }, false);
        lane.resolve(SID);
        // held over a renewal, unstamped until the lane adopts the new SID
        lane.hold(event(OTHER, 0));
        lane.hold(event(OTHER, 1));
        lane.adopt(OTHER);

        losses.set(2);
        lane.receiveAgain();
        lane.resume();

        assertThat(stamps).containsExactly(2L, 2L);
    }
}
