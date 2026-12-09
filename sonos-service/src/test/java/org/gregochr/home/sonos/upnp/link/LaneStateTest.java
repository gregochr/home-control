package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import org.gregochr.home.sonos.upnp.link.Lane.Event;
import org.junit.jupiter.api.Test;

/**
 * What a lane starts, keeps and reports at each step of a subscription's life, with an executor that only collects
 * the drains it is asked to run, so "a drain was started" is something a test can see.
 */
class LaneStateTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final String OTHER = "uuid:FAKE-SID-2";

    private final List<Long> applied = new ArrayList<>();
    private final List<Runnable> drains = new ArrayList<>();
    private int gaps;
    private final Executor queued = drains::add;
    private final Lane.Sink sink = new Lane.Sink() {
        @Override
        public void apply(Event event) {
            applied.add(event.seq());
        }

        @Override
        public void gap() {
            gaps++;
        }
    };

    private static Event event(String sid, long seq) {
        return new Event(sid, seq, "<e:propertyset/>");
    }

    private Lane lane(int capacity, boolean paused) {
        return new Lane(capacity, queued, sink, paused);
    }

    @Test
    void resolvingWithOnlyEventsOfAnotherSidRemovesThemAtOnceAndStartsNoDrain() {
        Lane lane = lane(8, true);
        lane.offer(event(OTHER, 0));

        lane.resolve(SID);

        assertThat(lane.size()).isZero();
        assertThat(drains).isEmpty();
        assertThat(gaps).isEqualTo(1);
    }

    @Test
    void resolvingWithNothingQueuedStartsNoDrainButLaterEventsDo() {
        Lane lane = lane(8, true);

        lane.resolve(SID);

        assertThat(drains).isEmpty();
        assertThat(gaps).isZero();
        lane.offer(event(SID, 0));
        assertThat(drains).hasSize(1);
    }

    @Test
    void resolvingKeepsTheEventsOfTheGrantedSidAndStartsOneDrain() {
        Lane lane = lane(8, true);
        lane.offer(event(SID, 0));
        lane.offer(event(OTHER, 0));
        lane.offer(event(SID, 1));

        lane.resolve(SID);

        assertThat(lane.size()).isEqualTo(2);
        assertThat(drains).hasSize(1);
        assertThat(gaps).isEqualTo(1);
        drains.get(0).run();
        assertThat(applied).containsExactly(0L, 1L);
    }

    @Test
    void aPausedLaneStartsNoDrainWhenAnEventArrives() {
        Lane lane = lane(8, true);

        lane.offer(event(SID, 0));

        assertThat(drains).isEmpty();
        assertThat(lane.size()).isEqualTo(1);
    }

    @Test
    void anOverflowingEventStartsNoDrainOfItsOwnAndIsAGap() {
        Lane lane = lane(1, false);
        lane.offer(event(SID, 0));
        assertThat(drains).hasSize(1);

        lane.offer(event(SID, 1));

        assertThat(gaps).isEqualTo(1);
        assertThat(lane.size()).isEqualTo(1);
        assertThat(drains).hasSize(1);
    }

    @Test
    void holdOfAnAdoptedSidsEventQueuesItAndSaysSoWithoutKeepingACopy() {
        Lane lane = lane(8, false);
        lane.adopt(SID);

        assertThat(lane.hold(event(SID, 0))).isTrue();

        assertThat(drains).hasSize(1);
        drains.get(0).run();
        assertThat(applied).containsExactly(0L);
        assertThat(lane.adopt(SID)).isFalse();
        assertThat(lane.size()).isZero();
    }

    @Test
    void holdOfAnotherSidsEventKeepsItApartAndSaysItWasNotAdopted() {
        Lane lane = lane(8, false);
        lane.adopt(SID);

        assertThat(lane.hold(event(OTHER, 0))).isFalse();

        assertThat(drains).isEmpty();
        assertThat(lane.size()).isZero();
        assertThat(lane.adopt(OTHER)).isTrue();
        assertThat(lane.size()).isEqualTo(1);
    }

    @Test
    void heldEventsBeyondTheCapacityAreAGapEachAndOnlyTheCapacityIsKept() {
        Lane lane = lane(2, false);

        assertThat(lane.hold(event(OTHER, 0))).isFalse();
        assertThat(lane.hold(event(OTHER, 1))).isFalse();
        assertThat(gaps).isZero();
        assertThat(lane.hold(event(OTHER, 2))).isFalse();
        assertThat(lane.hold(event(OTHER, 3))).isFalse();

        assertThat(gaps).isEqualTo(2);
        assertThat(lane.adopt(OTHER)).isTrue();
        assertThat(lane.size()).isEqualTo(2);
    }

    @Test
    void aClosedLaneHoldsNothingAndReportsItAsNotAdopted() {
        Lane lane = lane(8, false);
        lane.adopt(SID);
        lane.close();

        assertThat(lane.hold(event(SID, 0))).isFalse();
        assertThat(lane.hold(event(OTHER, 0))).isFalse();

        assertThat(drains).isEmpty();
        assertThat(lane.size()).isZero();
        assertThat(gaps).isZero();
    }

    @Test
    void aClosedLaneStartsNoDrainWhenAnEventArrives() {
        Lane lane = lane(8, false);
        lane.close();

        lane.offer(event(SID, 0));

        assertThat(drains).isEmpty();
        assertThat(lane.size()).isZero();
    }

    @Test
    void anEventOfAnotherSidThatIsQueuedIsSkippedAtDrainAndTheNextOfTheCurrentSidIsApplied() {
        Lane lane = lane(8, false);
        lane.adopt(SID);
        lane.offer(event(OTHER, 0));
        lane.offer(event(SID, 0));

        drains.get(0).run();

        assertThat(applied).containsExactly(0L);
        assertThat(lane.size()).isZero();
    }
}
