package org.gregochr.home.sonos.upnp.link;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.device.DeviceStatusProvider;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.upnp.SonosCalls;

/**
 * The {@link SonosTransport} the service uses: the single calls of {@link SonosCalls}, each result fed to
 * {@link PlayerHealth}, plus the cache, status and listeners. A command's {@link #readTopology} is always a new,
 * direct request that publishes through the cache's monotonic {@code offer}; it never joins a coalesced read, and it
 * never runs a listener's work. A call that finds a player's address no longer answering triggers a background
 * topology read.
 */
public final class LinkedTransport extends LinkedPlays implements DeviceStatusProvider {

    private final PlayerHealth health;
    private final TopologyCache cache;
    private final ListenerHub hub;
    private final Consumer<LinkKey> refresh;
    private final Runnable topologyTrigger;
    private final Supplier<Optional<PlayerId>> anchor;
    private final Supplier<HouseholdStatus> household;
    private final Supplier<DeviceStatus> status;
    private volatile Predicate<Object> countedLost = source -> false;
    private volatile Consumer<PlayerId> beforeAGrouping = from -> { };
    private volatile Consumer<PlayerId> failedGrouping = from -> { };
    private volatile Consumer<PlayerId> answeredGrouping = from -> { };

    LinkedTransport(SonosCalls calls, PlayerHealth health, TopologyCache cache, ListenerHub hub,
                    Consumer<LinkKey> refresh, Runnable topologyTrigger, Supplier<Optional<PlayerId>> anchor,
                    Supplier<HouseholdStatus> household, Supplier<DeviceStatus> status) {
        super(calls);
        this.health = health;
        this.cache = cache;
        this.hub = hub;
        this.refresh = refresh;
        this.topologyTrigger = topologyTrigger;
        this.anchor = anchor;
        this.household = household;
        this.status = status;
    }

    @Override
    public Optional<Topology> topology() {
        return cache.current();
    }

    /**
     * Says what to look at as a grouping is read, whoever reads it: as the call is made, and again before what it
     * brought is published, with the player read from. It is run on the reader's thread, which may hold a command's
     * locks and none of the link's.
     */
    void looksBeforeAGrouping(Consumer<PlayerId> look) {
        this.beforeAGrouping = look;
    }

    /** Says what to do when a command's read of the grouping is made and fails, on the command's thread. */
    void looksAtAFailedGrouping(Consumer<PlayerId> look) {
        this.failedGrouping = look;
    }

    /** Says what to do when any read of the grouping is answered, whoever made it, on that reader's thread. */
    void looksAtAnAnsweredGrouping(Consumer<PlayerId> look) {
        this.answeredGrouping = look;
    }

    /** The read a command makes. The link's own reads take a number and see to their failures themselves. */
    @Override
    public CallResult<Topology> readTopology(PlayerId from, Deadline deadline) {
        // with no address no call is made and nothing is learnt; a connect that times out is a call that failed
        boolean asked = addressable(from);
        CallResult<Topology> result = readTopology(from, deadline, cache.startRead());
        if (asked && !(result instanceof CallResult.Ok<?>)) {
            failedGrouping.accept(from);
        }
        return result;
    }

    /**
     * As {@link #readTopology(PlayerId, Deadline)}, for a read whose number was taken earlier from the cache, so that
     * what was recorded for the read (a discovered address) carries the number the read publishes under.
     *
     * @param from the player to ask
     * @param deadline when to give up
     * @param seq the read's number, from {@link TopologyCache#startRead()}
     * @return the topology, numbered, or why there is none
     */
    CallResult<Topology> readTopology(PlayerId from, Deadline deadline, long seq) {
        beforeAGrouping.accept(from);
        CallResult<Topology> result = tracked(from, () -> calls.readTopology(from, deadline));
        if (result instanceof CallResult.Ok<Topology> ok) {
            Topology numbered = ok.value().withReadSeq(seq);
            // ahead of the publish, which may ask for a read: a failure of that one is the first since this answer
            answeredGrouping.accept(from);
            // again, ahead of the publish: what was live as the call was made may not be by now
            beforeAGrouping.accept(from);
            cache.offer(numbered);
            return new CallResult.Ok<>(numbered);
        }
        return result;
    }

    @Override
    public CallResult<TransportState> transportInfo(PlayerId player, Deadline deadline) {
        return tracked(player, () -> calls.transportInfo(player, deadline));
    }

    @Override
    public CallResult<Void> play(PlayerId coordinator, Deadline deadline) {
        return tracked(coordinator, () -> calls.play(coordinator, deadline));
    }

    @Override
    public CallResult<Void> pause(PlayerId coordinator, Deadline deadline) {
        return tracked(coordinator, () -> calls.pause(coordinator, deadline));
    }

    @Override
    public CallResult<Void> next(PlayerId coordinator, Deadline deadline) {
        return tracked(coordinator, () -> calls.next(coordinator, deadline));
    }

    @Override
    public CallResult<Void> previous(PlayerId coordinator, Deadline deadline) {
        return tracked(coordinator, () -> calls.previous(coordinator, deadline));
    }

    @Override
    public CallResult<Integer> volume(PlayerId player, Deadline deadline) {
        return tracked(player, () -> calls.volume(player, deadline));
    }

    @Override
    public CallResult<Void> setVolume(PlayerId player, int volume, Deadline deadline) {
        return tracked(player, () -> calls.setVolume(player, volume, deadline));
    }

    @Override
    public CallResult<String> model(PlayerId player, Deadline deadline) {
        return tracked(player, () -> calls.model(player, deadline));
    }

    @Override
    public CallResult<Void> join(PlayerId player, PlayerId coordinator, Deadline deadline) {
        return tracked(player, () -> calls.join(player, coordinator, deadline));
    }

    @Override
    public CallResult<Void> leave(PlayerId player, Deadline deadline) {
        return tracked(player, () -> calls.leave(player, deadline));
    }

    @Override
    public CallResult<Void> load(PlayerId coordinator, Favourite favourite, String relayUri, boolean play,
                                 Deadlines deadlines) {
        return tracked(coordinator, () -> calls.load(coordinator, favourite, relayUri, play, deadlines));
    }

    @Override
    public CallResult<Playing> playing(PlayerId coordinator, Deadlines deadlines) {
        // Not noted in PlayerHealth at all: a reload sends on this answer at once, and noting it takes the health
        // monitor. Neither outcome is noted, as noting failures alone would let two timeouts add up across successes.
        CallResult<Playing> result = calls.playing(coordinator, deadlines);
        if (result instanceof CallResult.Unreachable<Playing>) {
            topologyTrigger.run();
        }
        return result;
    }

    @Override
    public CallResult<List<Favourite>> favourites(PlayerId from, Deadline deadline) {
        return tracked(from, () -> calls.favourites(from, deadline));
    }

    @Override
    public CallResult<List<Favourite>> favourites(Deadline deadline) {
        return anchor.get().map(player -> favourites(player, deadline))
            .orElseGet(() -> new CallResult.Unreachable<>(Reason.NO_ROUTE, Step.BROWSE));
    }

    /**
     * Reads what a player is loaded with.
     *
     * @param player the player
     * @param deadline when the call must be over
     * @return a partial report
     */
    CallResult<PlayerReport> mediaInfo(PlayerId player, Deadline deadline) {
        return tracked(player, () -> calls.mediaInfo(player, deadline));
    }

    CallResult<PlayerReport> positionInfo(PlayerId player, Deadline deadline) {
        return tracked(player, () -> calls.positionInfo(player, deadline));
    }

    @Override
    public CallResult<Boolean> mute(PlayerId player, Deadline deadline) {
        return tracked(player, () -> calls.mute(player, deadline));
    }

    @Override
    public CallResult<Void> setMute(PlayerId player, boolean muted, Deadline deadline) {
        return tracked(player, () -> calls.setMute(player, muted, deadline));
    }

    CallResult<Boolean> outputFixed(PlayerId player, Deadline deadline) {
        return tracked(player, () -> calls.outputFixed(player, deadline));
    }

    /** Whether there is an address to call the player at: without one a call of it is not made. */
    boolean addressable(PlayerId player) {
        return cache.addressOf(player).isPresent();
    }

    /** Says how to ask whether a source is counted lost: from any thread, holding no lock. */
    void readsLossesFrom(Predicate<Object> lost) {
        this.countedLost = lost;
    }

    @Override
    public boolean countedLost(PlayerId player, EventService service) {
        return countedLost.test(new LinkKey(player, service));
    }

    @Override
    public boolean countedLost(EventService service) {
        return countedLost.test(service);
    }

    @Override
    public void refresh(PlayerId player, EventService service) {
        refresh.accept(new LinkKey(player, service));
    }

    @Override
    public PlayerStatus status(PlayerId player) {
        return health.status(player);
    }

    @Override
    public HouseholdStatus household() {
        return household.get();
    }

    @Override
    public DeviceStatus status() {
        return status.get();
    }

    @Override
    public void addListener(DeviceListener listener) {
        hub.add(listener);
    }

    @Override
    <T> CallResult<T> tracked(PlayerId player, Supplier<CallResult<T>> call) {
        PlayerHealth.Mark mark = health.mark(player);
        CallResult<T> result = call.get();
        health.record(player, mark, result);
        if (result instanceof CallResult.Unreachable<T> unreachable && unreachable.step() != Step.READ_TOPOLOGY) {
            topologyTrigger.run();
        }
        return result;
    }

    /** Asks for the topology to be read again, in the background: a player stopped answering. */
    void readTopologyAgain() {
        topologyTrigger.run();
    }

    @Override
    public CallResult<Void> clear(PlayerId coordinator, Deadline deadline) {
        return tracked(coordinator, () -> calls.clear(coordinator, deadline));
    }
}
