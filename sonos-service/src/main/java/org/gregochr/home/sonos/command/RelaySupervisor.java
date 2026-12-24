package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Scheduler;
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
    private final RelayObserver observer;
    private final RelayFallbacks fallbacks;
    private final RelayLearning learning;
    private final RelayHandBack handBack;
    private final RejoinRestart rejoins;
    /** Held while a tick runs, so that two never run together. */
    private final ReentrantLock ticking = new ReentrantLock();

    /**
     * Creates the supervisor.
     *
     * @param parts what it works with
     * @param judges runs every read of a speaker and wait for a station, off the tick's thread
     * @param ticker the monotonic source
     * @param scheduler runs the one look that is due between two ticks
     */
    public RelaySupervisor(Parts parts, Executor judges, LongSupplier ticker, Scheduler scheduler) {
        this.parts = Objects.requireNonNull(parts, "parts");
        RelayReloads reloads = new RelayReloads(parts.queue(), parts.states(), parts.directory(), parts.plays(),
            parts.windows());
        RejoinClaim.World world = new RejoinClaim.World(parts.transport(), parts.counts(), parts.plays()::closed,
            ticker);
        RejoinWatch watch = new RejoinWatch(world,
            () -> scheduler.schedule(() -> judges.execute(this::settled), RejoinRestart.SETTLE));
        this.observer = new RelayObserver(parts.directory(), parts.plays(), parts.states(), parts.transport(), watch);
        this.rejoins = new RejoinRestart(watch, world, parts.directory(), parts.plays(), reloads, judges);
        this.fallbacks = new RelayFallbacks(parts.directory(), parts.plays(), reloads, parts.counts(),
            parts.transport());
        this.learning = new RelayLearning(parts.directory(), parts.plays(), reloads, parts.counts(), parts.states(),
            parts.transport(), judges, ticker);
        this.handBack = new RelayHandBack(reloads, parts.plays(), parts.counts(), parts.transport());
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
            rejoins.tick();
            handBack.recover();
            fallbacks.checkConnections();
            coordinators().stream().filter(coordinator -> !parts.plays().rooms().of(coordinator).leftOver)
                .forEach(coordinator -> {
                    fallbacks.watch(coordinator);
                    learning.watch(coordinator);
                });
            learning.movePending();
        } finally {
            ticking.unlock();
        }
    }

    /**
     * A pair that re-formed has had its time to settle: looks at it now rather than at the next tick, which could be
     * a second later. It never runs beside a tick: it waits for one under way, which waits for no speaker.
     */
    private void settled() {
        ticking.lock();
        try {
            if (!parts.plays().closed()) {
                rejoins.tick();
            }
        } finally {
            ticking.unlock();
        }
    }

    /**
     * Stops moving rooms onto the relay and queues the reload of every room on it back to its station. It waits only
     * for relay addresses already being sent, never for a tick.
     *
     * @param patience the longest to wait for those sends
     * @throws InterruptedException if interrupted while waiting
     */
    public void giveBack(Duration patience) throws InterruptedException {
        parts.plays().close(patience);
        handBack.handBack();
    }

    private List<PlayerId> coordinators() {
        return parts.transport().topology().map(topology -> topology.groups().stream().map(Group::coordinator)
            .filter(Objects::nonNull).toList()).orElse(List.of());
    }
}
