package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Level;
import org.gregochr.home.deck.events.MirrorFeed.Applied;
import org.gregochr.home.platform.client.follow.EventReader;
import org.gregochr.home.platform.client.follow.FollowedStream;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/** The mirror's bound and copy-on-write, and what the feed does with each decoded event, without a socket. */
class MirrorFeedTest {

    private static final String RUN = "run1";
    private static final HueGroupView DARK = new HueGroupView(true, false, false, 0.0, null, null, null, null,
        false);
    private static final HueGroupView LIT = new HueGroupView(true, false, true, 80.0, null, null, null, null, false);

    private final List<ServiceName> announced = new ArrayList<>();
    private final Mirror mirror = new Mirror(ServiceName.HUE, 3, announced::add);
    private final MirrorFeed feed = new MirrorFeed(mirror, "deck");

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
        Runnable announce = new MirrorFeed(throwing, "deck").handle(new EventReader("hue")
            .read(Envelopes.snapshot("hue", RUN, 1), "run1-1").orElseThrow());

        try (LogCapture log = new LogCapture()) {
            announce.run();

            assertThat(log.messages()).anyMatch(message -> message.contains("listener threw IllegalStateException"));
        }
    }

    @Test
    void aSnapshotReplacesEverything() {
        assertThat(feed.apply(snapshot(RUN, 4, "rooms/a", "rooms/b"))).isEqualTo(Applied.SNAPSHOT);
        assertThat(feed.apply(snapshot(RUN, 9, "rooms/a"))).isEqualTo(Applied.SNAPSHOT);

        assertThat(mirror.views()).containsOnlyKeys("rooms/a");
    }

    @Test
    void theListenerIsToldOnlyWhenTheCallerRunsWhatTheFeedHandsBack() {
        Runnable announce = feed.handle(new EventReader("hue")
            .read(Envelopes.snapshot("hue", RUN, 1), "run1-1").orElseThrow());

        assertThat(announced).as("nothing is told under the follower's lock").isEmpty();
        announce.run();
        assertThat(announced).containsExactly(ServiceName.HUE);
    }

    private void handle(String payload) {
        feed.handle(new EventReader("hue").read(payload, null).orElseThrow()).run();
    }

    @Test
    void onlyWhatChangedSomethingIsAnnounced() {
        handle(Envelopes.snapshot("hue", RUN, 1, Envelopes.resource("rooms/a", Envelopes.HUE_LIT, "null"),
            Envelopes.resource("rooms/b", Envelopes.HUE_LIT, "null"),
            Envelopes.resource("rooms/c", Envelopes.HUE_LIT, "null")));
        announced.clear();

        handle(Envelopes.occurrence("hue", RUN, 2));
        handle(Envelopes.state("hue", RUN, 3, "scenes/x", Envelopes.HUE_DARK, "null"));
        handle(Envelopes.command("hue", RUN, 4, "rooms/a",
            new Envelopes.Cmd("on", "failed", "cinelight", "t", "2026-12-05T10:00:00Z")));
        handle(Envelopes.state("hue", RUN, 5, "rooms/d", Envelopes.HUE_DARK, "null"));
        assertThat(announced).isEmpty();

        handle(Envelopes.state("hue", RUN, 6, "rooms/a", Envelopes.HUE_DARK, "null"));
        handle(Envelopes.command("hue", RUN, 7, "rooms/a",
            new Envelopes.Cmd("on", "failed", "deck", "t", "2026-12-05T10:00:00Z")));
        assertThat(announced).containsExactly(ServiceName.HUE, ServiceName.HUE);
    }

    @Test
    void theStreamOfEachServiceGoesByTheseNames() {
        URI uri = URI.create("http://127.0.0.1:1/v1/events");

        assertThat(MirrorFeed.stream(ServiceName.HUE, uri)).isEqualTo(new FollowedStream("hue", uri, "deck_adapter",
            "deck-events-hue", "deck-http-hue-", "deck-events-hue"));
        assertThat(MirrorFeed.stream(ServiceName.SONOS, uri)).isEqualTo(new FollowedStream("sonos", uri,
            "deck_adapter", "deck-events-sonos", "deck-http-sonos-", "deck-events-sonos"));
    }

    @Test
    void aPathItDoesNotKeepAndAnOccurrenceAreIgnored() {
        feed.apply(snapshot(RUN, 1, "rooms/a"));

        assertThat(feed.apply(change(RUN, 2, "scenes/x", null))).isEqualTo(Applied.IGNORED);
        assertThat(feed.apply(new Envelope.Other(RUN, 3))).isEqualTo(Applied.IGNORED);

        assertThat(mirror.views()).containsOnlyKeys("rooms/a");
    }

    @Test
    void aFullMirrorIgnoresANewPathAndLogsOncePerEpoch() {
        feed.apply(snapshot(RUN, 1, "rooms/a", "rooms/b", "rooms/c"));

        try (LogCapture log = new LogCapture()) {
            assertThat(feed.apply(change(RUN, 2, "rooms/d", LIT))).isEqualTo(Applied.IGNORED);
            assertThat(feed.apply(change(RUN, 3, "rooms/e", LIT))).isEqualTo(Applied.IGNORED);

            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.WARN
                && event.getFormattedMessage().contains("mirror is full")).hasSize(1);
        }
    }

    @Test
    void aSnapshotLargerThanTheBoundLogsOnceAndKeepsTheBound() {
        try (LogCapture log = new LogCapture()) {
            feed.apply(snapshot(RUN, 1, "rooms/a", "rooms/b", "rooms/c", "rooms/d", "rooms/e"));

            assertThat(mirror.views()).hasSize(3);
            assertThat(log.messages()).filteredOn(message -> message.contains("mirror is full")).hasSize(1);
        }
    }

    @Test
    void anUnexpectedShapeIsLoggedOncePerEpochAndTheNextEpochLogsAgain() {
        Envelope.Snapshot odd = new Envelope.Snapshot(RUN, 1, Map.of("rooms/a", HueGroupView.UNKNOWN),
            List.of("rooms/a"));

        try (LogCapture log = new LogCapture()) {
            feed.apply(odd);
            feed.apply(new Envelope.Change(RUN, 2, "rooms/a", HueGroupView.UNKNOWN, true));
            feed.apply(new Envelope.Snapshot(RUN, 3, odd.views(), odd.unexpected()));
            feed.apply(new Envelope.Snapshot("run2", 1, odd.views(), odd.unexpected()));

            assertThat(log.messages()).filteredOn(message -> message.contains("unexpected shape")).hasSize(2);
        }
    }

    @Test
    void failuresBecomeTheCandidateAndOtherOutcomesDoNot() {
        feed.apply(snapshot(RUN, 1, "rooms/a"));
        CommandOutcome failed = new CommandOutcome("rooms/a", "on", "failed", "t", "deck", null);
        CommandOutcome stale = new CommandOutcome("rooms/a", "on", "dropped_stale", null, "deck", null);
        CommandOutcome fine = new CommandOutcome("rooms/a", "on", "succeeded", null, "deck", null);

        assertThat(feed.apply(new Envelope.CommandEvent(RUN, 2, failed)))
            .isEqualTo(Applied.COMMAND);
        assertThat(mirror.latestFailure()).isEqualTo(failed);
        assertThat(feed.apply(new Envelope.CommandEvent(RUN, 3, fine)))
            .isEqualTo(Applied.IGNORED);
        assertThat(mirror.latestFailure()).isEqualTo(failed);
        assertThat(feed.apply(new Envelope.CommandEvent(RUN, 4, stale)))
            .isEqualTo(Applied.COMMAND);
        assertThat(mirror.latestFailure()).isEqualTo(stale);
    }

    @Test
    void aChangeWithAnExpectedShapeLogsNothingAboutShapes() {
        feed.apply(snapshot(RUN, 1, "rooms/a"));

        try (LogCapture log = new LogCapture()) {
            feed.apply(change(RUN, 2, "rooms/a", LIT));

            assertThat(log.messages()).noneMatch(message -> message.contains("unexpected shape"));
        }
    }

    @Test
    void anotherClientsFailureNeverBecomesTheDecksCandidateNorReplacesIt() {
        feed.apply(snapshot(RUN, 1, "rooms/a"));
        CommandOutcome mine = new CommandOutcome("rooms/a", "on", "failed", "t", "deck", null);
        CommandOutcome theirs = new CommandOutcome("rooms/a", "on", "failed", "t", "cinelight", null);
        CommandOutcome nobody = new CommandOutcome("rooms/a", "on", "dropped_stale", null, null, null);

        assertThat(feed.apply(new Envelope.CommandEvent(RUN, 2, theirs)))
            .isEqualTo(Applied.IGNORED);
        assertThat(mirror.latestFailure()).isNull();
        feed.apply(new Envelope.CommandEvent(RUN, 3, mine));
        assertThat(feed.apply(new Envelope.CommandEvent(RUN, 4, theirs)))
            .isEqualTo(Applied.IGNORED);
        assertThat(feed.apply(new Envelope.CommandEvent(RUN, 5, nobody)))
            .isEqualTo(Applied.IGNORED);

        assertThat(mirror.latestFailure()).isEqualTo(mine);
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
    void unexpectedShapesAreLoggedForTheFirstTwoThousandPathsOfAnEpochOnly() {
        try (LogCapture log = new LogCapture()) {
            List<String> paths = new ArrayList<>();
            for (int index = 0; index < 2_001; index++) {
                paths.add("rooms/room" + index);
            }

            feed.apply(new Envelope.Snapshot(RUN, 1, Map.of(), paths));

            assertThat(log.messages().stream().filter(message -> message.contains("unexpected shape")).count())
                .isEqualTo(2_000);
        }
    }
}
