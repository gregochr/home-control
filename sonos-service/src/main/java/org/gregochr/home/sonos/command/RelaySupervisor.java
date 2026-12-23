package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * What decides when a room moves between its station and the relay (docs/STEP-11.md). A tick, once a second, looks at
 * each coordinator; nothing here waits while holding a lock, and every move is a queued reload.
 */
public final class RelaySupervisor {

    /**
     * What the supervisor works with.
     *
     * @param directory the stations
     * @param plays what plays share with the supervisor
     * @param counts the accepted commands
     * @param queue queues the reloads
     * @param transport the speakers
     * @param states the assembler
     * @param windows told while a reload stops and starts rooms
     */
    public record Parts(RelayDirectory directory, RelayPlays plays, CommandCounts counts, ReloadQueue queue,
                        SonosTransport transport, RoomStates states, ReloadWindows windows) {
    }

    private final Parts parts;
    private final LongSupplier ticker;
    private final RelayObserver observer;
    private final RelayFallbacks fallbacks;
    private final RelayLearning learning;
    private final RelayHandBack handBack;
    /** Held while a tick runs, so that the hand-back starts after the tick under way. */
    private final ReentrantLock ticking = new ReentrantLock();

    /**
     * Creates the supervisor.
     *
     * @param parts what it works with
     * @param judges runs each wait for a station's verdict, off the tick's thread
     * @param ticker the monotonic source
     */
    public RelaySupervisor(Parts parts, Executor judges, LongSupplier ticker) {
        this.parts = Objects.requireNonNull(parts, "parts");
        this.ticker = ticker;
        RelayReloads reloads =
            new RelayReloads(parts.queue(), parts.states(), parts.plays(), parts.windows(), ticker);
        this.observer = new RelayObserver(parts.directory(), parts.plays(), parts.states(), parts.transport());
        this.fallbacks = new RelayFallbacks(parts.directory(), parts.plays(), reloads, parts.counts(), observer,
            parts.transport());
        this.learning = new RelayLearning(parts.directory(), parts.plays(), reloads, parts.counts(), parts.states(),
            parts.transport(), observer, judges, ticker);
        this.handBack = new RelayHandBack(observer, reloads, parts.plays(), parts.counts(), parts.transport(),
            ticker);
    }

    /**
     * The listener that must hear the speakers' reports.
     *
     * @return the listener
     */
    public DeviceListener listener() {
        return observer;
    }

    /** One look at everything; a tick that finds the last one still running does nothing. */
    public void tick() {
        if (!ticking.tryLock()) {
            return;
        }
        try {
            parts.states().relayStatus(parts.directory().status());
            if (parts.plays().closed()) {
                return;
            }
            handBack.recover();
            fallbacks.checkConnections();
            List<PlayerId> leftOver = List.copyOf(observer.leftOver());
            coordinators().stream().filter(coordinator -> !leftOver.contains(coordinator)).forEach(coordinator -> {
                fallbacks.watch(coordinator);
                learning.watch(coordinator);
            });
            learning.movePending();
        } finally {
            ticking.unlock();
        }
    }

    /**
     * Stops moving rooms onto the relay and hands every room on it back to its station.
     *
     * @param patience the longest to wait for the reloads
     * @throws InterruptedException if interrupted while waiting
     */
    public void handBack(Duration patience) throws InterruptedException {
        parts.plays().close();
        Deadline until = Deadline.after(ticker, patience);
        boolean alone = ticking.tryLock(patience.toNanos(), TimeUnit.NANOSECONDS);
        try {
            handBack.handBack(until.remaining());
        } finally {
            if (alone) {
                ticking.unlock();
            }
        }
    }

    private List<PlayerId> coordinators() {
        return parts.transport().topology().map(topology -> topology.groups().stream().map(Group::coordinator)
            .filter(Objects::nonNull).toList()).orElse(List.of());
    }
}
