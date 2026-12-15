package org.gregochr.home.sonos.testing;

import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideArtSource;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideTarget;

/**
 * The outside hosts of a test: a scripted lookup and a scripted answer per host name, a gate that holds every fetch
 * (or every lookup) until a test lets it go, and counts of how many lookups and fetches arrived and how many ran at
 * once. It never sleeps, resolves nothing and uses no network.
 */
public final class FakeOutsideArt implements OutsideArtSource {

    private final Map<String, Resolution> resolutions = new ConcurrentHashMap<>();
    private final Map<String, ArtResult> results = new ConcurrentHashMap<>();
    private final Map<String, Queue<ArtResult>> sequences = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> lookups = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> arrivals = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> running = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> mostRunning = new ConcurrentHashMap<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<Deadline> deadlines = new CopyOnWriteArrayList<>();
    private volatile Gate fetchGate;
    private volatile Gate lookupGate;

    /**
     * Scripts what a lookup of a host comes to, from now on. Without it a host resolves to a documentation address.
     *
     * @param host the host name
     * @param resolution what the lookup answers
     */
    public void resolves(String host, Resolution resolution) {
        resolutions.put(host, resolution);
    }

    /**
     * Scripts what every fetch from a host answers, from now on. Without it a host answers not found.
     *
     * @param host the host name
     * @param result what it answers
     */
    public void of(String host, ArtResult result) {
        results.put(host, result);
    }

    /**
     * Scripts the next fetches from a host, one answer each, in order; later ones get the standing answer.
     *
     * @param host the host name
     * @param answers what it answers, first first
     */
    public void sequence(String host, ArtResult... answers) {
        sequences.put(host, new ConcurrentLinkedQueue<>(List.of(answers)));
    }

    /**
     * Makes every fetch wait at a gate before it answers.
     *
     * @return the gate, which a test opens
     */
    public Gate hold() {
        Gate held = new Gate();
        fetchGate = held;
        return held;
    }

    /**
     * Makes every lookup wait at a gate before it answers.
     *
     * @return the gate, which a test opens
     */
    public Gate holdLookups() {
        Gate held = new Gate();
        lookupGate = held;
        return held;
    }

    /** Lets fetches and lookups through again. */
    public void unhold() {
        fetchGate = null;
        lookupGate = null;
    }

    /**
     * How many lookups reached the fake for a host.
     *
     * @param host the host name
     * @return the count
     */
    public int lookups(String host) {
        return lookups.getOrDefault(host, new AtomicInteger()).get();
    }

    /**
     * How many fetches reached a host.
     *
     * @param host the host name
     * @return the count
     */
    public int fetches(String host) {
        return arrivals.getOrDefault(host, new AtomicInteger()).get();
    }

    /**
     * The most fetches that ran against a host at one time.
     *
     * @param host the host name
     * @return the highest count seen
     */
    public int mostConcurrent(String host) {
        return mostRunning.getOrDefault(host, new AtomicInteger()).get();
    }

    /**
     * The paths that were asked for, in order.
     *
     * @return the paths
     */
    public List<String> paths() {
        return List.copyOf(paths);
    }

    /**
     * The deadline each fetch was given, in order of arrival.
     *
     * @return the deadlines
     */
    public List<Deadline> deadlines() {
        return List.copyOf(deadlines);
    }

    @Override
    public Resolution resolve(OutsideHost host, Deadline deadline) {
        lookups.computeIfAbsent(host.name(), key -> new AtomicInteger()).incrementAndGet();
        try {
            Gate held = lookupGate;
            if (held != null) {
                held.pass();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Resolution.Failed(new ArtResult.Interrupted());
        }
        return resolutions.getOrDefault(host.name(), new Resolution.Pinned(Ip.doc(10)));
    }

    @Override
    public ArtResult fetch(OutsideTarget target, Resolution.Pinned pinned, Deadline deadline) {
        String host = target.host().name();
        arrivals.computeIfAbsent(host, key -> new AtomicInteger()).incrementAndGet();
        paths.add(target.path().value());
        deadlines.add(deadline);
        int now = running.computeIfAbsent(host, key -> new AtomicInteger()).incrementAndGet();
        mostRunning.computeIfAbsent(host, key -> new AtomicInteger()).accumulateAndGet(now, Math::max);
        try {
            Gate held = fetchGate;
            if (held != null) {
                held.pass();
            }
            ArtResult next = sequences.getOrDefault(host, new ConcurrentLinkedQueue<>()).poll();
            return next != null ? next : results.getOrDefault(host, new ArtResult.NotFound());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ArtResult.Interrupted();
        } finally {
            running.get(host).decrementAndGet();
        }
    }
}
