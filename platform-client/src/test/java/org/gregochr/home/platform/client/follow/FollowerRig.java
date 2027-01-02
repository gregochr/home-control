package org.gregochr.home.platform.client.follow;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import org.gregochr.home.platform.client.testing.FakeEventServer;

import org.gregochr.home.platform.core.time.Waiter;

/** The follower on its own: its handler records what it is given and announces every snapshot and state. */
final class FollowerRig extends LoopBench {

    final List<StreamEvent> given = new CopyOnWriteArrayList<>();
    final AtomicInteger heartbeats = new AtomicInteger();
    final List<Instant> heard = new CopyOnWriteArrayList<>();
    final AtomicInteger disconnects = new AtomicInteger();
    final AtomicInteger unreadables = new AtomicInteger();
    /** Runs inside the handler, on each event; it may throw. */
    volatile Consumer<StreamEvent> onEvent = event -> { };
    volatile Runnable onDisconnect = () -> { };
    volatile Runnable onUnreadable = () -> { };

    private FollowerRig(String service, StreamSettings settings, UnaryOperator<URI> target, Waiter custom,
            Runnable beforeTail, StreamPosition start) throws IOException {
        follow(service, settings, target, custom, beforeTail, handler(), start);
    }

    /** What the rig records a handler being told. */
    StreamHandler handler() {
        return new StreamHandler() {
            @Override
            public Runnable handle(StreamEvent event) {
                given.add(event);
                onEvent.accept(event);
                return "snapshot".equals(event.type()) || "state".equals(event.type()) ? FollowerRig.this::told
                    : NOTHING;
            }

            @Override
            public void heartbeat() {
                heartbeats.incrementAndGet();
            }

            @Override
            public void heardUpTo(Instant upTo) {
                heard.add(upTo);
            }

            @Override
            public void disconnected() {
                disconnects.incrementAndGet();
                onDisconnect.run();
            }

            @Override
            public void unreadable() {
                unreadables.incrementAndGet();
                onUnreadable.run();
            }
        };
    }

    /** A service's stream with the names the adapter gives its own. */
    static FollowedStream stream(String service, URI eventsUri) {
        return new FollowedStream(service, eventsUri, "deck_adapter", "deck-events-" + service,
            "deck-http-" + service + "-", "deck-events-" + service);
    }

    static FollowerRig of(StreamSettings settings) throws IOException {
        return new FollowerRig("hue", settings, UnaryOperator.identity(), null, () -> { }, null);
    }

    static FollowerRig of(StreamSettings settings, UnaryOperator<URI> target) throws IOException {
        return new FollowerRig("hue", settings, target, null, () -> { }, null);
    }

    static FollowerRig of(StreamSettings settings, Waiter custom, Runnable beforeTail) throws IOException {
        return new FollowerRig("hue", settings, UnaryOperator.identity(), custom, beforeTail, null);
    }

    static FollowerRig from(StreamPosition start) throws IOException {
        return new FollowerRig("hue", hueSettings(), UnaryOperator.identity(), null, () -> { }, start);
    }

    static FollowerRig hue() throws IOException {
        return of(hueSettings());
    }

    /** A rig whose headers timeout is 300 ms real time, for the tests that wait it out. */
    static FollowerRig hueShortHeaders() throws IOException {
        return of(shortTimeouts(Duration.ofMillis(300), 1_048_576L));
    }

    /** Moves the clock on in 30-second steps, with a heartbeat each time so the idle timeout never fires. */
    void keepAliveFor(FakeEventServer.Connection connection, long total) throws InterruptedException {
        // The idle watch is scheduled by the loop thread just after the headers: move the clock only once it exists.
        until("the idle watch to be scheduled", () -> scheduler.pendingTasks() > 0);
        long done = 0;
        while (done < total) {
            long step = Math.min(30, total - done);
            scheduler.advance(Duration.ofSeconds(step));
            done += step;
            connection.send(": heartbeat\n\n");
            until("the heartbeat to count", () -> freshness.activityAge().isZero());
        }
    }

    /** The {@code seq} of each event given, in order. */
    List<Long> seqs() {
        return given.stream().map(StreamEvent::seq).toList();
    }
}
