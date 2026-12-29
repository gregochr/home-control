package org.gregochr.home.sonos.model;

import org.gregochr.home.sonos.device.TransportState;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;

/** The clock, what is still to happen, the timeline and the truth: everything that outlives a service restart. */
final class World {

    private record Happening(long at, long order, Runnable action) {
    }

    final ManualClock clock = new ManualClock();
    final ManualScheduler scheduler;
    final LongSupplier ticker;
    /** One sequence of draws for each purpose, so that a draw more for one moves no other. */
    private final Map<String, Random> draws = new HashMap<>();
    private final long seed;
    final Truth truth = new Truth();
    final List<Speaker> speakers = new ArrayList<>();
    final List<String> broken = new ArrayList<>();
    /** The kinds of thing this run reached that an even run seldom does. */
    final Set<String> reached = new TreeSet<>();
    private final List<String> timeline = new ArrayList<>();
    private final PriorityQueue<Happening> happenings =
        new PriorityQueue<>(Comparator.comparingLong(Happening::at).thenComparingLong(Happening::order));
    private final long start;
    private long orders;
    /** No more report is lost and no call is slow: the world is being let settle. */
    boolean quiet;
    /** Reports are lost until then. */
    long losingUntil;

    World(long seed, int rooms) {
        clock.coupleTicker(new ManualTicker());
        this.scheduler = new ManualScheduler(clock);
        this.ticker = clock.ticker();
        this.start = ticker.getAsLong();
        this.seed = seed;
        for (int number = 1; number <= rooms; number++) {
            speakers.add(new Speaker(number, InetAddress.ofLiteral("192.0.2." + (10 + number))));
        }
        this.losingUntil = start;
    }

    Speaker speaker(int number) {
        return speakers.get(number - 1);
    }

    long now() {
        return ticker.getAsLong();
    }

    void log(String what) {
        timeline.add(String.format("%8.2fs %s", (now() - start) / 1e9, what));
    }

    List<String> timeline() {
        return timeline;
    }

    void reach(String kind) {
        reached.add(kind);
    }

    void violated(String what) {
        log("!! " + what);
        broken.add(what);
    }

    void in(long millis, Runnable action) {
        happenings.add(new Happening(now() + Duration.ofMillis(millis).toNanos(), orders++, action));
    }

    private void advanceBy(long nanos) {
        if (nanos > 0) {
            scheduler.advance(Duration.ofNanos(nanos));
        }
    }

    /** Lets time pass, running what falls due; what is due may itself let time pass. */
    void run(Duration length, Runnable afterEach) {
        long until = now() + length.toNanos();
        while (true) {
            Happening next = happenings.peek();
            if (next == null || next.at() - until > 0) {
                break;
            }
            happenings.poll();
            advanceBy(next.at() - now());
            next.action().run();
            afterEach.run();
        }
        advanceBy(until - now());
    }

    /** A call to a speaker takes this long, and others act meanwhile. */
    void spend(long millis) {
        run(Duration.ofMillis(millis), () -> { });
    }

    /** The draws for one purpose, from the seed and the purpose's name. */
    Random draws(String purpose) {
        return draws.computeIfAbsent(purpose, name -> new Random(mixed(seed * 0x9E3779B97F4A7C15L + name.hashCode())));
    }

    /** The draws for one purpose of one room's speaker or station. */
    Random draws(String purpose, int room) {
        return draws(purpose + " " + room);
    }

    private static long mixed(long value) {
        long mixed = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94D049BB133111EBL;
        return mixed ^ (mixed >>> 31);
    }

    /** How long a call to a speaker takes to be answered. */
    long latency(int room) {
        Random random = draws("answer", room);
        int roll = random.nextInt(100);
        return roll < 90 || quiet ? 20 + random.nextInt(200) : 1_000 + random.nextInt(2_500);
    }

    /** What a pause of a radio station reads as: either, by STEP-11 11.1 and the AVTransport states. */
    TransportState pausedState(int room) {
        return draws("paused state", room).nextBoolean() ? TransportState.PAUSED : TransportState.STOPPED;
    }

    long reportDelay(int room) {
        Random random = draws("report delay", room);
        int roll = random.nextInt(100);
        if (quiet) {
            return 50 + random.nextInt(200);
        }
        return roll < 85 ? 50 + random.nextInt(1_000) : 2_000 + random.nextInt(6_000);
    }

    boolean lost(int room) {
        return !quiet && (losingUntil - now() > 0 || draws("lost report", room).nextInt(100) < 3);
    }
}
