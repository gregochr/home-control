package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import java.util.concurrent.atomic.AtomicReference;
import org.gregochr.home.platform.client.follow.StreamOrder.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The generation, epoch and sequence rules, the starting position and a handler that throws, without a socket. */
class StreamOrderTest {

    private static final String RUN = "run1";

    private final List<StreamEvent> given = new ArrayList<>();
    private final AtomicBoolean failing = new AtomicBoolean();
    private final AtomicInteger heartbeats = new AtomicInteger();
    private final AtomicInteger unreadables = new AtomicInteger();
    private final List<Instant> heard = new ArrayList<>();
    private final StreamHandler handler = new StreamHandler() {
        @Override
        public Runnable handle(StreamEvent event) {
            given.add(event);
            if (failing.get()) {
                throw new IllegalStateException("cannot take it");
            }
            return NOTHING;
        }

        @Override
        public void heartbeat() {
            heartbeats.incrementAndGet();
        }

        @Override
        public void unreadable() {
            unreadables.incrementAndGet();
        }

        @Override
        public void heardUpTo(Instant upTo) {
            heard.add(upTo);
        }
    };
    private final StreamOrder order = new StreamOrder(handler, null);

    private static StreamEvent event(String type, String epoch, long seq, String id) {
        return new StreamEvent(type, "hue", epoch, seq, null, null, id, "{}");
    }

    private static StreamEvent snapshot(String epoch, long seq) {
        return event("snapshot", epoch, seq, epoch + "-" + seq);
    }

    private static StreamEvent state(String epoch, long seq) {
        return event("state", epoch, seq, epoch + "-" + seq);
    }

    private Result apply(long generation, StreamEvent event) {
        return order.apply(generation, event).result();
    }

    @Test
    void aSnapshotSetsTheResumePointAndIsTakenEvenAtOrBelowTheLastSeq() {
        long generation = order.begin().generation();

        assertThat(apply(generation, snapshot(RUN, 9))).isEqualTo(Result.SNAPSHOT);
        assertThat(apply(generation, snapshot(RUN, 4))).isEqualTo(Result.SNAPSHOT);

        assertThat(order.lastEventId()).isEqualTo("run1-4");
        assertThat(order.epochChanges()).isZero();
    }

    @Test
    void aNewEpochsSnapshotCountsAsAnEpochChange() {
        long generation = order.begin().generation();
        apply(generation, snapshot(RUN, 4));

        apply(order.begin().generation(), snapshot("run2", 1));

        assertThat(order.epochChanges()).isEqualTo(1);
    }

    @Test
    void eventsOfEveryTypeAreTakenInOrderAndDuplicatesAreOnlyASignOfLife() {
        long generation = order.begin().generation();
        apply(generation, snapshot(RUN, 1));

        assertThat(apply(generation, state(RUN, 2))).isEqualTo(Result.DELIVERED);
        assertThat(apply(generation, state(RUN, 2))).isEqualTo(Result.DUPLICATE);
        assertThat(apply(generation, state(RUN, 1))).isEqualTo(Result.DUPLICATE);
        assertThat(apply(generation, event("brand-new-type", RUN, 9, "run1-9"))).isEqualTo(Result.DELIVERED);

        assertThat(given).extracting(StreamEvent::type).containsExactly("snapshot", "state", "brand-new-type");
        assertThat(order.lastEventId()).isEqualTo("run1-9");
        assertThat(heartbeats).hasValue(2);
    }

    @Test
    void anEventTheHandlerCouldNotTakeIsHandedOverAgain() {
        long generation = order.begin().generation();
        apply(generation, snapshot(RUN, 1));
        failing.set(true);

        assertThatThrownBy(() -> apply(generation, state(RUN, 2))).isInstanceOf(IllegalStateException.class);
        assertThat(order.lastEventId()).as("the position did not move").isEqualTo("run1-1");

        failing.set(false);
        long next = order.begin().generation();
        assertThat(apply(next, state(RUN, 2))).as("not a duplicate").isEqualTo(Result.DELIVERED);
        assertThat(order.lastEventId()).isEqualTo("run1-2");
    }

    @Test
    void aSnapshotTheHandlerCouldNotTakeChangesNeitherTheEpochNorTheResumePoint() {
        long generation = order.begin().generation();
        apply(generation, snapshot(RUN, 5));
        failing.set(true);
        long next = order.begin().generation();

        assertThatThrownBy(() -> apply(next, snapshot("run2", 1))).isInstanceOf(IllegalStateException.class);

        failing.set(false);
        assertThat(order.epochChanges()).isZero();
        StreamOrder.Opening opening = order.begin();
        assertThat(opening.resumeFrom()).isEqualTo("run1-5");
        assertThat(apply(opening.generation(), state(RUN, 6))).as("the old epoch still stands")
            .isEqualTo(Result.DELIVERED);
    }

    @Test
    void aFirstSnapshotTheHandlerCouldNotTakeLeavesNothingToResumeFrom() {
        failing.set(true);
        long generation = order.begin().generation();

        assertThatThrownBy(() -> apply(generation, snapshot(RUN, 1))).isInstanceOf(IllegalStateException.class);

        assertThat(order.begin().resumeFrom()).isNull();
    }

    @Test
    void aNonSnapshotFirstOnAFreshConnectionIsAProtocolErrorThatClearsTheResumePoint() {
        long generation = order.begin().generation();

        Result result = apply(generation, state(RUN, 2));

        assertThat(result).isEqualTo(Result.NOT_SNAPSHOT_FIRST);
        assertThat(result.protocolError()).isTrue();
        assertThat(order.lastEventId()).isNull();
        assertThat(order.protocolErrors()).isEqualTo(1);
        assertThat(given).isEmpty();
    }

    @Test
    void aResumedConnectionMayOpenWithAReplayButNotOfAnotherEpoch() {
        apply(order.begin().generation(), snapshot(RUN, 1));
        long resumed = order.begin().generation();

        assertThat(apply(resumed, state(RUN, 2))).isEqualTo(Result.DELIVERED);
        assertThat(apply(resumed, state("run2", 3))).isEqualTo(Result.EPOCH_MISMATCH);
        assertThat(order.lastEventId()).isNull();
    }

    @Test
    void aStartingPositionLetsAReplayInWithNoSnapshotIfItsEpochMatches() {
        StreamOrder started = new StreamOrder(handler, new StreamPosition(RUN, 7, "run1-7"));
        StreamOrder.Opening opening = started.begin();

        assertThat(opening.resumeFrom()).isEqualTo("run1-7");
        assertThat(started.apply(opening.generation(), state(RUN, 7)).result()).isEqualTo(Result.DUPLICATE);
        assertThat(started.apply(opening.generation(), state(RUN, 8)).result()).isEqualTo(Result.DELIVERED);
        assertThat(given).extracting(StreamEvent::seq).containsExactly(8L);
    }

    @Test
    void aStartingPositionRefusesAReplayOfAnotherEpochButTakesItsSnapshot() {
        StreamOrder started = new StreamOrder(handler, new StreamPosition(RUN, 7, "run1-7"));
        long generation = started.begin().generation();

        assertThat(started.apply(generation, state("run2", 8)).result()).isEqualTo(Result.EPOCH_MISMATCH);

        StreamOrder.Opening next = started.begin();
        assertThat(next.resumeFrom()).isNull();
        assertThat(started.apply(next.generation(), snapshot("run2", 1)).result()).isEqualTo(Result.SNAPSHOT);
        assertThat(started.epochChanges()).as("against the starting position's epoch").isEqualTo(1);
    }

    @Test
    void aStartingPositionWithNoIdStartsFromASnapshot() {
        StreamOrder started = new StreamOrder(handler, new StreamPosition(RUN, 7, null));
        StreamOrder.Opening opening = started.begin();

        assertThat(opening.resumeFrom()).isNull();
        assertThat(started.apply(opening.generation(), state(RUN, 8)).result()).isEqualTo(Result.NOT_SNAPSHOT_FIRST);
    }

    @Test
    void anEventFromAnOlderGenerationIsDroppedWithoutBeingCounted() {
        long old = order.begin().generation();
        long current = order.begin().generation();

        assertThat(apply(old, snapshot(RUN, 1))).isEqualTo(Result.DROPPED);
        assertThat(apply(current, snapshot(RUN, 1))).isEqualTo(Result.SNAPSHOT);
        order.sequenceBroken(old);
        order.heartbeat(old);

        assertThat(order.protocolErrors()).as("a late break from the old connection is not counted").isZero();
        assertThat(order.lastEventId()).isEqualTo("run1-1");
        assertThat(unreadables).hasValue(0);
        assertThat(heartbeats).hasValue(0);
    }

    @Test
    void aBrokenSequenceForgetsTheResumePointAndSaysSo() {
        long generation = order.begin().generation();
        apply(generation, snapshot(RUN, 1));

        order.sequenceBroken(generation);

        assertThat(order.lastEventId()).isNull();
        assertThat(order.protocolErrors()).isEqualTo(1);
        assertThat(unreadables).hasValue(1);
    }

    @Test
    void aSignOfLifeIsNotPassedOnBeforeAFreshConnectionsFirstEvent() {
        long generation = order.begin().generation();
        order.heartbeat(generation);
        assertThat(heartbeats).hasValue(0);

        apply(generation, snapshot(RUN, 1));
        order.heartbeat(generation);
        assertThat(heartbeats).hasValue(1);

        order.heartbeat(order.begin().generation());
        assertThat(heartbeats).as("a resumed connection").hasValue(2);
    }

    @Test
    void anIdThatIsNotEpochDashDigitsIsNeitherKeptNorHandedOver() {
        long generation = order.begin().generation();
        for (String bad : new String[] {null, "", "run1", "run1-", "-5", "run 1-5", "run1-5x", "run1-é"}) {
            apply(generation, event("snapshot", RUN, 1, bad));
            assertThat(order.lastEventId()).as("id " + bad).isNull();
            assertThat(given.getLast().id()).as("id " + bad).isNull();
        }
        apply(generation, event("snapshot", RUN, 1, "6f1c-0000-4000-123456789012345678"));
        assertThat(order.lastEventId()).isEqualTo("6f1c-0000-4000-123456789012345678");
        assertThat(given.getLast().id()).isEqualTo("6f1c-0000-4000-123456789012345678");
    }

    @Test
    void aHandlerThatOnlyTakesEventsIgnoresEverythingElseItIsTold() {
        StreamOrder plain = new StreamOrder(event -> StreamHandler.NOTHING, null);
        long generation = plain.begin().generation();
        plain.apply(generation, snapshot(RUN, 1));

        plain.heartbeat(generation);
        plain.sequenceBroken(generation);
        plain.disconnected();

        assertThat(plain.protocolErrors()).isEqualTo(1);
    }

    @Test
    void aSecondEventWithNoSnapshotBeforeItIsRefusedToo() {
        long generation = order.begin().generation();
        apply(generation, state(RUN, 1));

        assertThat(apply(generation, state(RUN, 2))).isEqualTo(Result.NO_SNAPSHOT_YET);
        assertThat(order.protocolErrors()).isEqualTo(2);
        assertThat(given).isEmpty();
    }

    @Test
    void nothingIsTakenFromAConnectionOnceItIsSaidToBeOver() {
        long generation = order.begin().generation();
        apply(generation, snapshot(RUN, 1));

        order.disconnected();

        assertThat(apply(generation, state(RUN, 2))).isEqualTo(Result.DROPPED);
        order.heartbeat(generation);
        order.sequenceBroken(generation);
        assertThat(order.lastEventId()).isEqualTo("run1-1");
        assertThat(heartbeats).hasValue(0);
        assertThat(unreadables).hasValue(0);
    }

    @Test
    void eachConnectionGetsAGenerationLaterThanTheLast() {
        long first = order.begin().generation();
        long second = order.begin().generation();

        assertThat(first).isLessThan(second);
    }

    @Test
    void aPositionNeedsAnEpochASeqAndAnEventId() {
        assertThatThrownBy(() -> new StreamPosition(null, 1, null)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("epoch");
        assertThatThrownBy(() -> new StreamPosition("", 1, null)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("epoch");
        assertThatThrownBy(() -> new StreamPosition(RUN, -1, null)).hasMessageContaining("seq");
        assertThatThrownBy(() -> new StreamPosition(RUN, 1, "nonsense")).hasMessageContaining("id");
        assertThat(new StreamPosition(RUN, 0, null).seq()).isZero();
    }
    @Test
    void neitherTheFirstSnapshotNorAnotherOfTheSameEpochIsAChangeOfEpoch() {
        long generation = order.begin().generation();
        assertThat(apply(generation, snapshot(RUN, 1))).isEqualTo(Result.SNAPSHOT);
        assertThat(apply(generation, snapshot(RUN, 2))).isEqualTo(Result.SNAPSHOT);

        assertThat(order.epochChanges()).isZero();
    }

    @Test
    void nothingOfAClosedOrderReachesTheHandler() {
        long generation = order.begin().generation();
        apply(generation, snapshot(RUN, 1));
        order.close();

        assertThat(apply(generation, state(RUN, 2))).isEqualTo(Result.DROPPED);
        order.heardUpTo(generation, Instant.EPOCH);
        order.heartbeat(generation);
        order.sequenceBroken(generation);

        assertThat(heard).isEmpty();
        assertThat(given).hasSize(1);
        assertThat(heartbeats).hasValue(0);
        assertThat(unreadables).hasValue(0);
    }

    @Test
    void nothingOfAnEarlierConnectionReachesTheHandler() {
        long earlier = order.begin().generation();
        apply(earlier, snapshot(RUN, 1));
        order.disconnected();
        order.begin();

        assertThat(apply(earlier, state(RUN, 2))).isEqualTo(Result.DROPPED);
        order.heardUpTo(earlier, Instant.EPOCH);
        order.heartbeat(earlier);
        order.sequenceBroken(earlier);

        assertThat(heard).isEmpty();
        assertThat(given).hasSize(1);
        assertThat(heartbeats).hasValue(0);
        assertThat(unreadables).hasValue(0);
        assertThat(order.protocolErrors()).isZero();
    }

    /** A handler that is closing the follower as it gives an event up hears nothing more of it. */
    @Test
    void aSkipThatFindsTheOrderClosedSaysNothingMore() {
        AtomicReference<StreamOrder> own = new AtomicReference<>();
        own.set(new StreamOrder(new StreamHandler() {
            @Override
            public Runnable handle(StreamEvent event) {
                own.get().close();
                throw new UnusableEvent("never");
            }

            @Override
            public void unreadable() {
                unreadables.incrementAndGet();
            }
        }, null));

        Result result = own.get().apply(own.get().begin().generation(), snapshot(RUN, 1)).result();

        assertThat(result).isEqualTo(Result.SKIPPED);
        assertThat(unreadables).hasValue(0);
    }

    @ParameterizedTest
    @EnumSource(Result.class)
    void onlyAnEventTakenOrSentAgainIsAGoodSign(Result result) {
        assertThat(result.good())
            .isEqualTo(result == Result.SNAPSHOT || result == Result.DELIVERED || result == Result.DUPLICATE);
    }
}
