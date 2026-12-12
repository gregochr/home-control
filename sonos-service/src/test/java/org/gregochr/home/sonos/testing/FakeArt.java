package org.gregochr.home.sonos.testing;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * The art of an in-memory household: scripted answers per speaker, a gate that holds every fetch until a test lets it
 * go, and counts of how many fetches arrived and how many ran at once. It never sleeps and never uses the network.
 */
public final class FakeArt implements ArtSource {

    private final FakeSonos sonos;
    private final Map<PlayerId, ArtResult> results = new ConcurrentHashMap<>();
    private final Map<PlayerId, Runnable> beforeAnswer = new ConcurrentHashMap<>();
    private final Map<PlayerId, Queue<ArtResult>> sequences = new ConcurrentHashMap<>();
    private final Map<PlayerId, AtomicInteger> arrivals = new ConcurrentHashMap<>();
    private final Map<PlayerId, AtomicInteger> running = new ConcurrentHashMap<>();
    private final Map<PlayerId, AtomicInteger> mostRunning = new ConcurrentHashMap<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<Deadline> deadlines = new CopyOnWriteArrayList<>();
    private volatile Gate gate;

    FakeArt(FakeSonos sonos) {
        this.sonos = sonos;
    }

    /**
     * Scripts what a speaker answers to every art fetch from now on.
     *
     * @param player the player's number
     * @param result what it answers
     */
    public void of(int player, ArtResult result) {
        results.put(FakeIds.player(player), result);
    }

    /**
     * Scripts the next fetches from a speaker, one answer each, in order; later ones get the standing answer.
     *
     * @param player the player's number
     * @param answers what it answers, first first
     */
    public void sequence(int player, ArtResult... answers) {
        sequences.put(FakeIds.player(player), new ConcurrentLinkedQueue<>(List.of(answers)));
    }

    /**
     * Makes every fetch wait at a gate before it answers.
     *
     * @return the gate, which a test opens
     */
    /**
     * Runs an action once, when the next fetch from this player arrives and before it is answered: for a change in the
     * household that happens while a fetch is under way.
     *
     * @param player the player
     * @param action what to do
     */
    public void beforeAnswering(int player, Runnable action) {
        beforeAnswer.put(FakeIds.player(player), action);
    }

    public Gate hold() {
        Gate held = new Gate();
        gate = held;
        return held;
    }

    /** Lets fetches through again. */
    public void unhold() {
        gate = null;
    }

    /**
     * How many fetches reached a speaker.
     *
     * @param player the player's number
     * @return the count
     */
    public int fetches(int player) {
        return arrivals.getOrDefault(FakeIds.player(player), new AtomicInteger()).get();
    }

    /**
     * The most fetches that ran against a speaker at one time.
     *
     * @param player the player's number
     * @return the highest count seen
     */
    public int mostConcurrent(int player) {
        return mostRunning.getOrDefault(FakeIds.player(player), new AtomicInteger()).get();
    }

    /**
     * The paths that were asked for, in order.
     *
     * @return the paths
     */
    public List<String> paths() {
        return List.copyOf(paths);
    }

    /** Forgets every script, count and gate. */
    /**
     * The deadline each fetch was given, in order of arrival.
     *
     * @return the deadlines
     */
    public List<Deadline> deadlines() {
        return List.copyOf(deadlines);
    }

    void reset() {
        results.clear();
        sequences.clear();
        arrivals.clear();
        mostRunning.clear();
        paths.clear();
        deadlines.clear();
        beforeAnswer.clear();
        gate = null;
    }

    @Override
    public ArtResult fetch(PlayerId source, ArtPath path, Deadline deadline) {
        arrivals.computeIfAbsent(source, key -> new AtomicInteger()).incrementAndGet();
        paths.add(path.value());
        deadlines.add(deadline);
        Runnable before = beforeAnswer.remove(source);
        if (before != null) {
            before.run();
        }
        int now = running.computeIfAbsent(source, key -> new AtomicInteger()).incrementAndGet();
        mostRunning.computeIfAbsent(source, key -> new AtomicInteger()).accumulateAndGet(now, Math::max);
        try {
            Gate held = gate;
            if (held != null) {
                held.pass();
            }
            ArtResult next = sequences.getOrDefault(source, new ConcurrentLinkedQueue<>()).poll();
            return next != null ? next : results.getOrDefault(source, new ArtResult.NotFound());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ArtResult.Interrupted();
        } finally {
            running.get(source).decrementAndGet();
        }
    }

    @Override
    public Optional<InetSocketAddress> address(PlayerId player) {
        return sonos.topology().flatMap(known -> known.player(player)).map(Player::address);
    }
}
