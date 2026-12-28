package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds the household and its first topology, and again whenever no player of it is reachable (STEP-4,
 * "Discovery"): SSDP and mDNS together, then seeds, then the last known addresses, with a wait that starts at
 * {@code rediscoveryMin}, doubles to {@code rediscoveryMax} and resets on success. Once a household is chosen it is
 * fixed for the life of the process; another that appears later is logged once and ignored. One attempt runs at a
 * time.
 */
final class Bootstrap {

    private static final Logger LOG = LoggerFactory.getLogger(Bootstrap.class);

    /** Reads the topology from a player, publishing it under the number given. */
    @FunctionalInterface
    interface TopologyReader {

        /**
         * Reads the topology.
         *
         * @param from the player to ask
         * @param deadline when to give up
         * @param readSeq the read's number
         * @return the result
         */
        CallResult<Topology> read(PlayerId from, Deadline deadline, long readSeq);
    }

    private final HouseholdFinder finder;
    private final HouseholdState state;
    private final String pin;
    private final TopologyCache cache;
    private final TopologyReader reader;
    private final Scheduler scheduler;
    private final Executor executor;
    private final LongSupplier ticker;
    private final LinkTimings timings;
    private final Runnable changed;
    private final AtomicBoolean active = new AtomicBoolean();
    private final AtomicInteger unfinished = new AtomicInteger();
    private volatile boolean stopped;
    private boolean nothingLogged;
    private Duration backoff;

    Bootstrap(HouseholdFinder finder, HouseholdState state, String pin, TopologyCache cache,
              TopologyReader reader, Scheduler scheduler, Executor executor, LongSupplier ticker,
              LinkTimings timings, Runnable changed) {
        this.finder = finder;
        this.state = state;
        this.pin = pin;
        this.cache = cache;
        this.reader = reader;
        this.scheduler = scheduler;
        this.executor = executor;
        this.ticker = ticker;
        this.timings = timings;
        this.changed = changed;
        this.backoff = timings.rediscoveryMin();
    }

    /** Ends the work: no attempt starts, and none that is waiting to retry runs. */
    void stop() {
        stopped = true;
    }

    /**
     * Whether no attempt is queued or running. An attempt counts from the moment it is handed to the executor, so a
     * kick that has not started running yet is not idle, and it ends only after both discovery rounds, the confirming
     * and the notice of the change are done. A retry that is waiting for its time does not count, and once the work
     * is stopped no attempt is handed to the executor any more, so an idle stopped bootstrap stays idle.
     *
     * @return true if no attempt is queued or running
     */
    boolean idle() {
        return unfinished.get() == 0;
    }

    /**
     * Hands an attempt to the executor, counted until it ends. Each submission counts down exactly once, whether its
     * task ends (also by throwing, even inline inside {@code execute}) or the executor refuses it, whichever comes
     * first: the flag is per submission.
     */
    private void submit() {
        AtomicBoolean counted = new AtomicBoolean(true);
        unfinished.incrementAndGet();
        try {
            executor.execute(() -> {
                try {
                    attempt();
                } finally {
                    countDown(counted);
                }
            });
        } catch (RuntimeException e) {
            countDown(counted);
            throw e;
        }
    }

    private void countDown(AtomicBoolean counted) {
        if (counted.compareAndSet(true, false)) {
            unfinished.decrementAndGet();
        }
    }

    /** Starts looking, unless an attempt is already under way or the work has been stopped. */
    void kick() {
        if (!stopped && active.compareAndSet(false, true)) {
            submit();
        }
    }

    private void attempt() {
        if (stopped) {
            active.set(false);
            return;
        }
        boolean found = false;
        try {
            found = search();
        } finally {
            state.searched();
            if (found) {
                backoff = timings.rediscoveryMin();
                active.set(false);
            } else {
                Duration wait = backoff;
                backoff = wait.multipliedBy(2).compareTo(timings.rediscoveryMax()) > 0 ? timings.rediscoveryMax()
                    : wait.multipliedBy(2);
                scheduleRetry(wait);
            }
            // a search that threw has ended too, and that is news
            changed.run();
        }
    }

    /** Schedules the next attempt, unless the work was stopped meanwhile: the scheduler may be shut down by then. */
    private void scheduleRetry(Duration wait) {
        if (stopped) {
            return;
        }
        try {
            scheduler.schedule(() -> {
                if (!stopped) {
                    submit();
                }
            }, wait);
        } catch (RejectedExecutionException e) {
            // The scheduler was shut down between the check and the call: only a stop does that, and a stopped
            // bootstrap starts nothing, so there is nothing to reset.
            if (!stopped) {
                throw e;
            }
        }
    }

    private boolean search() {
        List<InetSocketAddress> known = cache.current().map(Topology::players)
            .map(players -> players.stream().map(Player::address).toList()).orElse(List.of());
        String chosen = state.chosen();
        HouseholdFinder.Result result = finder.find(known,
            household -> HouseholdSelection.wanted(pin, chosen, household), HouseholdSelection.open(pin, chosen));
        if (result.confirmed().isEmpty()) {
            state.none();
            if (!nothingLogged) {
                // Once for a run of misses, not once per try: the wait between tries is short at first.
                nothingLogged = true;
                LOG.info("Discovery found no speaker; it is tried again with a growing wait, up to {}",
                    timings.rediscoveryMax());
            }
            return false;
        }
        nothingLogged = false;
        state.confirm(Set.copyOf(result.confirmed().stream().map(SsdpReplies.Found::household).toList()));
        HouseholdSelection.Selection selection = HouseholdSelection.select(pin, state.confirmed(), state.chosen());
        state.apply(selection, result.method());
        selection.ignored().stream().filter(state::firstIgnored).forEach(id -> LOG.warn(
            "Another household was found and is ignored; the one followed is fixed until a restart id={}",
            HouseholdIds.hashed(id)));
        if (selection.chosen() == null) {
            LOG.warn("No household could be chosen choice={}", selection.choice());
            return false;
        }
        return result.confirmed().stream().filter(found -> found.household().equals(selection.chosen()))
            .anyMatch(this::readFrom);
    }

    private boolean readFrom(SsdpReplies.Found found) {
        long readSeq = cache.startRead();
        cache.bootstrap(found.id(), found.address(), readSeq);
        try {
            return reader.read(found.id(), Deadline.after(ticker, timings.confirmTimeout()), readSeq)
                instanceof CallResult.Ok<Topology>;
        } finally {
            // Done with it however the read ended, an exception included: a read that failed must not keep
            // overriding the address the topology gives the speaker, and one that published outranks it already.
            cache.forget(found.id(), readSeq);
        }
    }
}
