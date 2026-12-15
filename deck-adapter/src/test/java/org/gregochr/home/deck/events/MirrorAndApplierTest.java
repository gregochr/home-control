package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Level;
import org.gregochr.home.deck.events.StreamApplier.Result;
import org.gregochr.home.deck.testing.LogCapture;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/** The mirror's bound and copy-on-write, and the applier's epoch, generation and sequence rules, without a socket. */
class MirrorAndApplierTest {

    private static final String RUN = "run1";
    private static final HueGroupView DARK = new HueGroupView(true, false, false, 0.0, null, null, null, null,
        false);
    private static final HueGroupView LIT = new HueGroupView(true, false, true, 80.0, null, null, null, null, false);

    private final List<ServiceName> announced = new ArrayList<>();
    private final Mirror mirror = new Mirror(ServiceName.HUE, 3, announced::add);
    private final StreamApplier applier = new StreamApplier(ServiceName.HUE, mirror, "deck");

    private static Envelope.Snapshot snapshot(String epoch, long seq, String... paths) {
        Map<String, View> views = new LinkedHashMap<>();
        for (String path : paths) {
            views.put(path, LIT);
        }
        return new Envelope.Snapshot(epoch, seq, views, List.of());
    }

    private static Envelope.Change change(String epoch, long seq, String path, View view) {
        return new Envelope.Change(epoch, seq, path, view, false);
    }

    @Test
    void aMirrorKeepsAtMostItsBoundAndSaysHowManyDidNotFit() {
        Map<String, View> views = new LinkedHashMap<>();
        for (int index = 0; index < 5; index++) {
            views.put("rooms/r" + index, LIT);
        }

        int dropped = mirror.locked(() -> mirror.replace(RUN, views));

        assertThat(dropped).isEqualTo(2);
        assertThat(mirror.views()).containsOnlyKeys("rooms/r0", "rooms/r1", "rooms/r2");
        assertThat(mirror.epoch()).isEqualTo(RUN);
    }

    @Test
    void aFullMirrorStillUpdatesWhatItHoldsButRefusesANewPath() {
        mirror.locked(() -> mirror.replace(RUN, snapshot(RUN, 1, "rooms/a", "rooms/b", "rooms/c").views()));

        assertThat(mirror.locked(() -> mirror.put("rooms/a", DARK))).isTrue();
        assertThat(mirror.locked(() -> mirror.put("rooms/d", DARK))).isFalse();

        assertThat(mirror.view("rooms/a")).contains(DARK);
        assertThat(mirror.view("rooms/d")).isEmpty();
    }

    @Test
    void aMapHandedOutNeverChanges() {
        mirror.locked(() -> mirror.replace(RUN, snapshot(RUN, 1, "rooms/a").views()));
        Map<String, View> before = mirror.views();

        mirror.locked(() -> mirror.put("rooms/b", DARK));

        assertThat(before).containsOnlyKeys("rooms/a");
        assertThat(mirror.views()).containsOnlyKeys("rooms/a", "rooms/b");
        assertThat(mirror.service()).isEqualTo(ServiceName.HUE);
    }

    @Test
    void aListenerThatThrowsIsLoggedAndTheStreamGoesOn() {
        Mirror throwing = new Mirror(ServiceName.HUE, 3, service -> {
            throw new IllegalStateException("broken listener");
        });
        StreamApplier own = new StreamApplier(ServiceName.HUE, throwing, "deck");
        long generation = own.begin(false);

        try (LogCapture log = new LogCapture()) {
            assertThat(own.apply(generation, snapshot(RUN, 1, "rooms/a"), "run1-1")).isEqualTo(Result.SNAPSHOT);

            assertThat(log.messages()).anyMatch(message -> message.contains("listener threw IllegalStateException"));
        }
    }

    @Test
    void aSnapshotReplacesEverythingAndSetsTheResumePoint() {
        long generation = applier.begin(false);

        assertThat(applier.apply(generation, snapshot(RUN, 4, "rooms/a", "rooms/b"), "run1-4"))
            .isEqualTo(Result.SNAPSHOT);
        assertThat(applier.apply(generation, snapshot(RUN, 9, "rooms/a"), "run1-9")).isEqualTo(Result.SNAPSHOT);

        assertThat(mirror.views()).containsOnlyKeys("rooms/a");
        assertThat(applier.lastEventId()).isEqualTo("run1-9");
        assertThat(announced).hasSize(2);
        assertThat(applier.epochChanges()).isZero();
    }

    @Test
    void aNewEpochsSnapshotCountsAsAnEpochChange() {
        long generation = applier.begin(false);
        applier.apply(generation, snapshot(RUN, 4, "rooms/a"), "run1-4");

        long next = applier.begin(true);
        applier.apply(next, snapshot("run2", 1, "rooms/a"), "run2-1");

        assertThat(applier.epochChanges()).isEqualTo(1);
        assertThat(mirror.epoch()).isEqualTo("run2");
    }

    @Test
    void stateEventsApplyInOrderAndSkipDuplicatesButNotGaps() {
        long generation = applier.begin(false);
        applier.apply(generation, snapshot(RUN, 1, "rooms/a"), "run1-1");

        assertThat(applier.apply(generation, change(RUN, 2, "rooms/a", DARK), "run1-2")).isEqualTo(Result.STATE);
        assertThat(applier.apply(generation, change(RUN, 2, "rooms/a", LIT), "run1-2")).isEqualTo(Result.DUPLICATE);
        assertThat(applier.apply(generation, change(RUN, 1, "rooms/a", LIT), "run1-1")).isEqualTo(Result.DUPLICATE);
        assertThat(applier.apply(generation, change(RUN, 9, "rooms/a", LIT), "run1-9")).isEqualTo(Result.STATE);

        assertThat(mirror.view("rooms/a")).contains(LIT);
        assertThat(applier.lastEventId()).isEqualTo("run1-9");
        assertThat(announced).hasSize(3);
    }

    @Test
    void aPathItDoesNotKeepAndAnOccurrenceAreIgnoredButAdvanceTheResumePoint() {
        long generation = applier.begin(false);
        applier.apply(generation, snapshot(RUN, 1, "rooms/a"), "run1-1");

        assertThat(applier.apply(generation, change(RUN, 2, "scenes/x", null), "run1-2")).isEqualTo(Result.IGNORED);
        assertThat(applier.apply(generation, new Envelope.Other(RUN, 3), "run1-3")).isEqualTo(Result.IGNORED);

        assertThat(applier.lastEventId()).isEqualTo("run1-3");
        assertThat(announced).hasSize(1);
    }

    @Test
    void aFullMirrorIgnoresANewPathAndLogsOncePerEpoch() {
        long generation = applier.begin(false);
        applier.apply(generation, snapshot(RUN, 1, "rooms/a", "rooms/b", "rooms/c"), "run1-1");

        try (LogCapture log = new LogCapture()) {
            assertThat(applier.apply(generation, change(RUN, 2, "rooms/d", LIT), "run1-2")).isEqualTo(Result.IGNORED);
            assertThat(applier.apply(generation, change(RUN, 3, "rooms/e", LIT), "run1-3")).isEqualTo(Result.IGNORED);

            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.WARN
                && event.getFormattedMessage().contains("mirror is full")).hasSize(1);
        }
    }

    @Test
    void aSnapshotLargerThanTheBoundLogsOnceAndKeepsTheBound() {
        long generation = applier.begin(false);

        try (LogCapture log = new LogCapture()) {
            applier.apply(generation, snapshot(RUN, 1, "rooms/a", "rooms/b", "rooms/c", "rooms/d", "rooms/e"),
                "run1-1");

            assertThat(mirror.views()).hasSize(3);
            assertThat(log.messages()).filteredOn(message -> message.contains("mirror is full")).hasSize(1);
        }
    }

    @Test
    void anUnexpectedShapeIsLoggedOncePerEpochAndTheNextEpochLogsAgain() {
        long generation = applier.begin(false);
        Envelope.Snapshot odd = new Envelope.Snapshot(RUN, 1, Map.of("rooms/a", HueGroupView.UNKNOWN),
            List.of("rooms/a"));

        try (LogCapture log = new LogCapture()) {
            applier.apply(generation, odd, "run1-1");
            applier.apply(generation, new Envelope.Change(RUN, 2, "rooms/a", HueGroupView.UNKNOWN, true), "run1-2");
            applier.apply(generation, new Envelope.Snapshot("run2", 1, odd.views(), odd.unexpected()), "run2-1");

            assertThat(log.messages()).filteredOn(message -> message.contains("unexpected shape")).hasSize(2);
        }
    }

    @Test
    void failuresBecomeTheCandidateAndOtherOutcomesDoNot() {
        long generation = applier.begin(false);
        applier.apply(generation, snapshot(RUN, 1, "rooms/a"), "run1-1");
        CommandOutcome failed = new CommandOutcome("rooms/a", "on", "failed", "t", "deck", null);
        CommandOutcome stale = new CommandOutcome("rooms/a", "on", "dropped_stale", null, "deck", null);
        CommandOutcome fine = new CommandOutcome("rooms/a", "on", "succeeded", null, "deck", null);

        assertThat(applier.apply(generation, new Envelope.CommandEvent(RUN, 2, failed), "run1-2"))
            .isEqualTo(Result.COMMAND);
        assertThat(mirror.latestFailure()).isEqualTo(failed);
        assertThat(applier.apply(generation, new Envelope.CommandEvent(RUN, 3, fine), "run1-3"))
            .isEqualTo(Result.IGNORED);
        assertThat(mirror.latestFailure()).isEqualTo(failed);
        assertThat(applier.apply(generation, new Envelope.CommandEvent(RUN, 4, stale), "run1-4"))
            .isEqualTo(Result.COMMAND);
        assertThat(mirror.latestFailure()).isEqualTo(stale);
    }

    @Test
    void aChangeWithAnExpectedShapeLogsNothingAboutShapes() {
        long generation = applier.begin(false);
        applier.apply(generation, snapshot(RUN, 1, "rooms/a"), "run1-1");

        try (LogCapture log = new LogCapture()) {
            applier.apply(generation, change(RUN, 2, "rooms/a", LIT), "run1-2");

            assertThat(log.messages()).noneMatch(message -> message.contains("unexpected shape"));
        }
    }

    @Test
    void anotherClientsFailureNeverBecomesTheDecksCandidateNorReplacesIt() {
        long generation = applier.begin(false);
        applier.apply(generation, snapshot(RUN, 1, "rooms/a"), "run1-1");
        CommandOutcome mine = new CommandOutcome("rooms/a", "on", "failed", "t", "deck", null);
        CommandOutcome theirs = new CommandOutcome("rooms/a", "on", "failed", "t", "cinelight", null);
        CommandOutcome nobody = new CommandOutcome("rooms/a", "on", "dropped_stale", null, null, null);

        assertThat(applier.apply(generation, new Envelope.CommandEvent(RUN, 2, theirs), "run1-2"))
            .isEqualTo(Result.IGNORED);
        assertThat(mirror.latestFailure()).isNull();
        applier.apply(generation, new Envelope.CommandEvent(RUN, 3, mine), "run1-3");
        assertThat(applier.apply(generation, new Envelope.CommandEvent(RUN, 4, theirs), "run1-4"))
            .isEqualTo(Result.IGNORED);
        assertThat(applier.apply(generation, new Envelope.CommandEvent(RUN, 5, nobody), "run1-5"))
            .isEqualTo(Result.IGNORED);

        assertThat(mirror.latestFailure()).isEqualTo(mine);
    }

    @Test
    void aNonSnapshotFirstOnAFreshConnectionIsAProtocolErrorThatClearsTheResumePoint() {
        long generation = applier.begin(false);

        Result result = applier.apply(generation, change(RUN, 2, "rooms/a", LIT), "run1-2");

        assertThat(result).isEqualTo(Result.NOT_SNAPSHOT_FIRST);
        assertThat(result.protocolError()).isTrue();
        assertThat(applier.lastEventId()).isNull();
        assertThat(applier.protocolErrors()).isEqualTo(1);
        assertThat(announced).isEmpty();
    }

    @Test
    void aResumedConnectionMayOpenWithAReplayedEventButNeedsASnapshotSomewhereBefore() {
        long first = applier.begin(false);
        applier.apply(first, snapshot(RUN, 1, "rooms/a"), "run1-1");
        long resumed = applier.begin(true);

        assertThat(applier.apply(resumed, change(RUN, 2, "rooms/a", DARK), "run1-2")).isEqualTo(Result.STATE);
        assertThat(applier.apply(resumed, change("run2", 3, "rooms/a", LIT), "run2-3"))
            .isEqualTo(Result.EPOCH_MISMATCH);
        assertThat(applier.lastEventId()).isNull();
    }

    @Test
    void aResumedConnectionWithNoSnapshotEverSeenIsAProtocolError() {
        long generation = applier.begin(true);

        assertThat(applier.apply(generation, change(RUN, 2, "rooms/a", LIT), "run1-2"))
            .isEqualTo(Result.NO_SNAPSHOT_YET);
    }

    @Test
    void anEventFromAnOlderGenerationIsDroppedWithoutBeingCounted() {
        long old = applier.begin(false);
        long current = applier.begin(false);

        assertThat(applier.apply(old, snapshot(RUN, 1, "rooms/a"), "run1-1")).isEqualTo(Result.DROPPED);
        assertThat(applier.apply(current, snapshot(RUN, 1, "rooms/b"), "run1-1")).isEqualTo(Result.SNAPSHOT);
        applier.sequenceBroken(old);

        assertThat(mirror.views()).containsOnlyKeys("rooms/b");
        assertThat(applier.protocolErrors()).as("a late break from the old connection is not counted").isZero();
        assertThat(applier.lastEventId()).isEqualTo("run1-1");
    }

    @Test
    void aBrokenSequenceForgetsTheResumePoint() {
        long generation = applier.begin(false);
        applier.apply(generation, snapshot(RUN, 1, "rooms/a"), "run1-1");

        applier.sequenceBroken(generation);

        assertThat(applier.lastEventId()).isNull();
        assertThat(applier.protocolErrors()).isEqualTo(1);
    }

    @Test
    void anIdThatIsNotEpochDashDigitsIsNotKept() {
        long generation = applier.begin(false);
        for (String bad : new String[] {null, "", "run1", "run1-", "-5", "run 1-5", "run1-5x", "run1-é"}) {
            applier.apply(generation, snapshot(RUN, 1, "rooms/a"), bad);
            assertThat(applier.lastEventId()).as("id " + bad).isNull();
        }
        applier.apply(generation, snapshot(RUN, 1, "rooms/a"), "6f1c-0000-4000-123456789012345678");
        assertThat(applier.lastEventId()).isEqualTo("6f1c-0000-4000-123456789012345678");
    }

    @Test
    void aReaderNeverSeesTheEpochOfOneSnapshotWithTheViewsOfAnother() throws Exception {
        Mirror mirror = new Mirror(ServiceName.HUE, 10, changed -> { });
        AtomicBoolean writing = new AtomicBoolean(true);
        AtomicBoolean abandoned = new AtomicBoolean();
        AtomicInteger reads = new AtomicInteger();
        // The writer keeps publishing until the reader has read while it wrote, so the two always overlap. It also
        // stops at the patience deadline, so a mirror that never publishes fails the assertion below, not hangs.
        long giveUp = System.nanoTime() + TestPatience.PATIENCE.toNanos();
        Thread writer = new Thread(() -> {
            try {
                for (int round = 0; (round < 50_000 || reads.get() < 100) && !abandoned.get()
                    && System.nanoTime() - giveUp < 0; round++) {
                    boolean even = round % 2 == 0;
                    MirrorKit.snapshot(mirror, even ? "even" : "odd",
                        Map.of("rooms/lounge", new HueGroupView(even, false, null, null, null, null, null, null,
                            false)));
                }
            } finally {
                writing.set(false);
            }
        }, "mirror-writer");
        writer.start();

        try {
            while (writing.get()) {
                Mirror.Contents contents = mirror.current();
                if (contents.epoch() != null) {
                    HueGroupView view = (HueGroupView) contents.views().get("rooms/lounge");
                    assertThat(view.online()).as("epoch " + contents.epoch())
                        .isEqualTo("even".equals(contents.epoch()));
                    reads.incrementAndGet();
                }
            }
        } finally {
            abandoned.set(true);
            Bounded.join(writer);
        }

        assertThat(reads).hasValueGreaterThanOrEqualTo(100);
    }

    @Test
    void eachConnectionGetsAGenerationLaterThanTheLast() {
        StreamApplier applier = new StreamApplier(ServiceName.HUE,
            new Mirror(ServiceName.HUE, 10, changed -> { }), "deck");

        long first = applier.begin(false);
        long second = applier.begin(true);
        long third = applier.begin(true);

        assertThat(first).isLessThan(second);
        assertThat(second).isLessThan(third);
    }

    @Test
    void unexpectedShapesAreLoggedForTheFirstTwoThousandPathsOfAnEpochOnly() {
        try (LogCapture log = new LogCapture()) {
            StreamApplier applier = new StreamApplier(ServiceName.HUE,
                new Mirror(ServiceName.HUE, 10, changed -> { }), "deck");
            List<String> paths = new ArrayList<>();
            for (int index = 0; index < 2_001; index++) {
                paths.add("rooms/room" + index);
            }

            applier.apply(applier.begin(false), new Envelope.Snapshot(RUN, 1, Map.of(), paths), RUN + "-1");

            assertThat(log.messages().stream().filter(message -> message.contains("unexpected shape")).count())
                .isEqualTo(2_000);
        }
    }
}
