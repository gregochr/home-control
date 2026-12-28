package org.gregochr.home.deck.deck;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.gregochr.home.deck.events.CommandOutcome;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.platform.client.follow.LinkState;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * Everything the deck shows, computed and handed to a {@link VariableSink} (STEP-5 5b): the projection of each
 * service's mirror, {@code *_link}, {@code *_sync_ts}, {@code deck_sync_ts} and {@code deck_last_error}.
 *
 * <p>It runs on whichever thread calls it (a stream's thread when a mirror changes, the scheduler's for the ticks)
 * and holds one lock for each pass, taking the mirror's contents inside it, so a later pass never offers older
 * values than an earlier one. A pass only computes and offers; the sink never blocks.
 *
 * <p><b>Time.</b> Elapsed time (the ten seconds an error stays, the period of each tick) is measured on the
 * monotonic ticker, through {@link Deadline} and the scheduler, so a step of the wall clock changes none of it. The
 * wall clock is read for two times of day only: the unix seconds written to the {@code *_sync_ts} variables, and the
 * age of a failure's {@code finishedAt} (a time the service wrote) when it is first seen.
 */
public final class VariableFeed {

    /** How often the link states are looked at, so a change shows within about a second. */
    public static final Duration LINK_CHECK_PERIOD = Duration.ofSeconds(1);

    /** How long a failed command's text stays, and how recent its end must be to be shown at all. */
    public static final Duration ERROR_SHOWN = Duration.ofSeconds(10);

    private static final String OFFLINE = LinkState.OFFLINE.wire();

    /**
     * What the feed measures time with.
     *
     * @param clock the wall clock, for times of day only
     * @param ticker the monotonic ticker, for every elapsed time
     * @param scheduler runs the ticks
     */
    public record Environment(Clock clock, LongSupplier ticker, Scheduler scheduler) {
    }

    private final DeckLayout layout;
    private final Function<ServiceName, Mirror> mirrors;
    private final LinkSource links;
    private final VariableSink sink;
    private final Environment environment;
    private final VariableProjector projector;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<ServiceName, LinkState> lastLink = new EnumMap<>(ServiceName.class);
    private CommandOutcome lastShown;
    private String errorText = "";
    private Deadline errorUntil;
    private ScheduledHandle errorTimer;
    private boolean stopped;
    private ScheduledHandle linkTimer;
    private ScheduledHandle syncTimer;

    /**
     * Creates the feed. It offers nothing until a mirror changes or it is {@link #start started}.
     *
     * @param layout which resources the deck shows, and the sync period
     * @param mirrors finds a service's mirror
     * @param links reads a stream's link state
     * @param sink takes the values
     * @param environment the clock, ticker and scheduler
     */
    public VariableFeed(DeckLayout layout, Function<ServiceName, Mirror> mirrors, LinkSource links,
            VariableSink sink, Environment environment) {
        this.layout = layout;
        this.mirrors = mirrors;
        this.links = links;
        this.sink = sink;
        this.environment = environment;
        this.projector = new VariableProjector(layout);
    }

    /**
     * Starts the two ticks and makes a first pass, so Companion gets the links, the sync time and an empty error
     * text at once.
     */
    public void start() {
        lock.lock();
        try {
            if (linkTimer != null) {
                throw new IllegalStateException("The variable feed was already started");
            }
            linkTimer = environment.scheduler().scheduleAtFixedRate(this::tick, LINK_CHECK_PERIOD,
                LINK_CHECK_PERIOD);
            syncTimer = environment.scheduler().scheduleAtFixedRate(this::syncTick, layout.syncPeriod(),
                layout.syncPeriod());
            Map<String, String> first = new LinkedHashMap<>();
            errorInto(first);
            linksInto(first);
            syncInto(first);
            sink.offer(first);
        } finally {
            lock.unlock();
        }
    }

    /** Cancels the ticks and any pending error clear. */
    public void stop() {
        lock.lock();
        try {
            stopped = true;
            cancel(linkTimer);
            cancel(syncTimer);
            cancel(errorTimer);
        } finally {
            lock.unlock();
        }
    }

    /**
     * What to push when the adapter shuts down: each stream's {@code *_link} as {@code offline}, and nothing else.
     * {@code *_online} is a fact about the bridge and the household, which are still online and still answer the
     * buttons while the adapter is stopped.
     *
     * @return the variables and their values, in a stable order
     */
    public Map<String, String> shutdownValues() {
        Map<String, String> values = new LinkedHashMap<>();
        for (ServiceName service : layout.services()) {
            values.put(VariableNames.link(service), OFFLINE);
        }
        return values;
    }

    /**
     * Tells the feed that a service's mirror changed: projects it, and looks at the links and the error again.
     *
     * @param service the service whose mirror changed
     */
    public void mirrorChanged(ServiceName service) {
        lock.lock();
        try {
            if (stopped) {
                return;
            }
            Map<String, String> values = new LinkedHashMap<>();
            projectInto(service, values);
            errorInto(values);
            linksInto(values);
            sink.offer(values);
        } finally {
            lock.unlock();
        }
    }

    /** The once-a-second pass: link states (a change or a stream becoming fresh shows at once), the error clear. */
    void tick() {
        lock.lock();
        try {
            if (stopped) {
                return;
            }
            Map<String, String> values = new LinkedHashMap<>();
            errorInto(values);
            linksInto(values);
            sink.offer(values);
        } finally {
            lock.unlock();
        }
    }

    /** The {@code sync-period} pass: {@code deck_sync_ts}, and the sync time of each stream that is fresh. */
    void syncTick() {
        lock.lock();
        try {
            if (stopped) {
                return;
            }
            Map<String, String> values = new LinkedHashMap<>();
            syncInto(values);
            sink.offer(values);
        } finally {
            lock.unlock();
        }
    }

    private void projectInto(ServiceName service, Map<String, String> values) {
        Mirror.Contents contents = mirrors.apply(service).current();
        if (contents.epoch() == null) {
            // Nothing is known about a service before its first snapshot: only its link is pushed (STEP-5).
            return;
        }
        values.putAll(switch (service) {
            case HUE -> projector.hue(contents.views());
            case SONOS -> projector.sonos(contents.views());
            case MUSIC -> projector.music(contents.views());
        });
    }

    private void linksInto(Map<String, String> values) {
        for (ServiceName service : layout.services()) {
            LinkState state = links.link(service);
            LinkState before = lastLink.put(service, state);
            values.put(VariableNames.link(service), state.wire());
            if (state == LinkState.OK && before != LinkState.OK) {
                values.put(VariableNames.syncTs(service), now());
            }
        }
    }

    private void syncInto(Map<String, String> values) {
        values.put(VariableNames.DECK_SYNC_TS, now());
        for (ServiceName service : layout.services()) {
            if (links.link(service) == LinkState.OK) {
                values.put(VariableNames.syncTs(service), now());
            }
        }
    }

    private String now() {
        return Long.toString(environment.clock().instant().getEpochSecond());
    }

    private void errorInto(Map<String, String> values) {
        if (errorUntil != null && errorUntil.hasPassed()) {
            errorText = "";
            errorUntil = null;
        }
        CommandOutcome newest = newestFailure();
        if (newest != null && !newest.equals(lastShown) && recent(newest.finishedAt())) {
            lastShown = newest;
            errorText = ErrorText.of(newest);
            errorUntil = Deadline.after(environment.ticker(), ERROR_SHOWN);
            cancel(errorTimer);
            // The clear is judged by the ticker Deadline above but triggered by this timer, which may fire up to a
            // second after the Deadline passes; the one-second link tick catches it at the latest.
            errorTimer = environment.scheduler().schedule(this::tick, ERROR_SHOWN);
        }
        values.put(VariableNames.DECK_LAST_ERROR, errorText);
    }

    /** The failure that ended last, of any service, among those that say when they ended. */
    private CommandOutcome newestFailure() {
        CommandOutcome newest = null;
        for (ServiceName service : ServiceName.values()) {
            CommandOutcome candidate = mirrors.apply(service).latestFailure();
            if (candidate != null && candidate.finishedAt() != null
                && (newest == null || candidate.finishedAt().isAfter(newest.finishedAt()))) {
                newest = candidate;
            }
        }
        return newest;
    }

    /** A replay of an old failure must not show: only an end within the last ten seconds of the wall clock does. */
    private boolean recent(Instant finishedAt) {
        return !finishedAt.isBefore(environment.clock().instant().minus(ERROR_SHOWN));
    }

    private static void cancel(ScheduledHandle handle) {
        if (handle != null) {
            handle.cancel();
        }
    }
}
