package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;

/**
 * A {@link SubscriptionManager} wired to a fake speaker, a manual clock and scheduler, a real {@link PlayerHealth} and
 * a recording owner. With a direct executor everything a call causes has happened when it returns; with virtual
 * threads a test holds a response at the speaker and waits for it.
 */
final class SubHarness implements AutoCloseable {

    static final PlayerId PLAYER = FakeIds.player(1);
    static final LinkKey KEY = new LinkKey(PLAYER, EventService.AV_TRANSPORT);
    static final String PATH = GenaClient.path(EventService.AV_TRANSPORT);
    static final String BASE = "http://192.0.2.1:3400";

    /** What a lane's sink was told. */
    static final class Sink implements Lane.Sink {
        final List<Long> applied = new CopyOnWriteArrayList<>();
        final AtomicInteger gaps = new AtomicInteger();

        @Override
        public void apply(Lane.Event event) {
            applied.add(event.seq());
        }

        @Override
        public void gap() {
            gaps.incrementAndGet();
        }
    }

    final ManualClock clock = new ManualClock();
    final ManualScheduler scheduler = new ManualScheduler(clock);
    final FakeSpeaker speaker = FakeSpeaker.start();
    final PlayerHealth health = new PlayerHealth(player -> { });
    final List<LinkKey> fullReads = new CopyOnWriteArrayList<>();
    final AtomicInteger silenceChanges = new AtomicInteger();
    final Map<LinkKey, Sink> sinks = new ConcurrentHashMap<>();
    final GenaClient gena;
    final SubscriptionManager manager;
    private final ExecutorService threads;
    volatile Optional<String> callbackBase = Optional.of(BASE);

    SubHarness(LinkTimings timings, boolean virtualThreads) {
        this(timings, virtualThreads, false);
    }

    /** With {@code leakyCancel}, a cancelled timer still fires: the race of a timer already past its cancel. */
    SubHarness(LinkTimings timings, boolean virtualThreads, boolean leakyCancel) {
        this.gena = new GenaClient(clock, TestPatience.NETWORK, 1_000_000);
        this.threads = virtualThreads ? Executors.newVirtualThreadPerTaskExecutor() : null;
        Executor executor = virtualThreads ? threads : Runnable::run;
        health.track(PLAYER);
        this.manager = new SubscriptionManager(gena, clock, leakyCancel ? leaky() : scheduler, executor, timings,
            health, owner());
    }

    private Scheduler leaky() {
        return new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                scheduler.schedule(task, delay);
                return () -> { };
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                scheduler.scheduleAtFixedRate(task, initialDelay, period);
                return () -> { };
            }
        };
    }

    private SubscriptionManager.Owner owner() {
        return new SubscriptionManager.Owner() {
            @Override
            public Optional<String> callbackBase() {
                return callbackBase;
            }

            @Override
            public Lane.Sink sinkFor(LinkKey key) {
                return sinks.computeIfAbsent(key, k -> new Sink());
            }

            @Override
            public void fullRead(LinkKey key) {
                fullReads.add(key);
            }

            @Override
            public void silenceChanged() {
                silenceChanges.incrementAndGet();
            }
        };
    }

    InetSocketAddress address() {
        return speaker.address();
    }

    Sink sink() {
        return sinks.computeIfAbsent(KEY, k -> new Sink());
    }

    void ensure() {
        manager.ensure(KEY, address(), 1);
    }

    /** Programs every SUBSCRIBE (and renewal) to be granted with a SID and a lease. */
    void grant(String sid, int seconds) {
        speaker.always(FakeSpeaker.subscribe(PATH), granted(sid, seconds));
    }

    static Answer granted(String sid, int seconds) {
        // No pooled connection survives, so a speaker that is gone is refused rather than reset.
        return new Answer(200, "", Map.of("SID", sid, "TIMEOUT", "Second-" + seconds, "Connection", "close"));
    }

    /** Programs every UNSUBSCRIBE to be accepted. */
    void acceptUnsubscribe() {
        speaker.always(FakeSpeaker.unsubscribe(PATH), new Answer(200, "", Map.of()));
    }

    /** The requests of a method the speaker has seen. */
    List<FakeSpeaker.Recorded> seen(String method) {
        return speaker.requests().stream().filter(request -> request.method().equals(method)).toList();
    }

    /** The callback token of the nth SUBSCRIBE (counting from 0) that carried a callback. */
    String token(int n) {
        List<FakeSpeaker.Recorded> subscribes = seen("SUBSCRIBE").stream()
            .filter(request -> request.headers().containsKey("callback")).toList();
        String callback = subscribes.get(n).headers().get("callback");
        return callback.substring(callback.indexOf("/notify/") + "/notify/".length(), callback.length() - 1);
    }

    /** The SIDs sent in UNSUBSCRIBEs, in order. */
    List<String> unsubscribedSids() {
        return seen("UNSUBSCRIBE").stream().map(request -> request.headers().get("sid")).toList();
    }

    static Lane.Event event(String sid, long seq) {
        return new Lane.Event(sid, seq, "<e:propertyset/>");
    }

    @Override
    public void close() {
        speaker.close();
        if (threads != null) {
            threads.close();
        }
        gena.close();
    }
}
