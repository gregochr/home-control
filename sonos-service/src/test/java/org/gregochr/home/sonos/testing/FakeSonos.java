package org.gregochr.home.sonos.testing;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;

/**
 * An in-memory {@code SonosTransport}: speakers with a volume and a transport state, a log of every call, calls that
 * fail on demand, and calls that wait at a gate a test opens. It never sleeps and never uses the network.
 */
public final class FakeSonos extends FakeRelayCalls {

    /** One call the fake received. */
    public record Call(String text, Deadline deadline) {
    }

    /** The kinds of call that only read a device, whatever caused them. Every other kind is a command. */
    private static final Set<String> READ_ONLY = Set.of("readTopology", "transportInfo", "volume", "mute",
        "favourites", "model", "refresh", "playing");

    private final FakeArt art = new FakeArt(this);
    private final List<DeviceListener> listeners = new CopyOnWriteArrayList<>();
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final Map<PlayerId, Integer> volumes = new ConcurrentHashMap<>();
    private final Map<PlayerId, Boolean> mutes = new ConcurrentHashMap<>();
    private final Map<PlayerId, String> models = new ConcurrentHashMap<>();
    private final Map<PlayerId, PlayerStatus> statuses = new ConcurrentHashMap<>();
    private final Map<PlayerId, PlayerStatus> later = new ConcurrentHashMap<>();
    private final Map<String, ArrayDeque<CallResult.Failure<?>>> failures = new ConcurrentHashMap<>();
    private final Map<String, CallResult.Failure<?>> standing = new ConcurrentHashMap<>();
    private final Map<String, Gate> gates = new ConcurrentHashMap<>();
    private final ArrayDeque<CallResult<Topology>> reads = new ArrayDeque<>();
    private volatile Consumer<String> afterLogging = text -> { };
    private volatile Consumer<Deadlines> compound = deadlines -> { };
    private final List<StreamTarget> streams = new CopyOnWriteArrayList<>();
    private final List<String> favouriteIds = new CopyOnWriteArrayList<>();
    private volatile boolean regroupsApply = true;
    private volatile CallResult<FavouritePlay> favouritePlay = new CallResult.Ok<>(FavouritePlay.played("x-test:fv"));
    private volatile Topology topology;
    private volatile CallResult<List<Favourite>> favourites = new CallResult.Ok<>(List.of());
    private volatile HouseholdStatus household = FakeIds.household();

    /** The number a fake player has, 1 to 9. */
    public static int number(PlayerId player) {
        return FakeIds.PLAYERS.indexOf(player.uuid()) + 1;
    }

    /** What the household's SonosTransport answers. */
    public void household(HouseholdStatus status) {
        this.household = status;
    }

    /** Sets the volume the fake player reports to a read. */
    public void volumeOf(int player, int volume) {
        volumes.put(FakeIds.player(player), volume);
    }

    /** Sets whether a fake player reports itself muted to a read. */
    public void muteOf(int player, boolean muted) {
        mutes.put(FakeIds.player(player), muted);
    }

    /** Whether a fake player is muted now (not muted unless a test or a call set it). */
    public boolean mutedNow(int player) {
        return mutes.getOrDefault(FakeIds.player(player), false);
    }

    /** Sets the transport state a fake player reports to a read. */
    public void transportOf(int player, TransportState state) {
        transports.put(FakeIds.player(player), state);
    }

    /** Sets a fake player's model. */
    public void modelOf(int player, String model) {
        models.put(FakeIds.player(player), model);
    }

    /** Sets the whole status of a player and says it changed. */
    public void status(int player, PlayerStatus status) {
        statuses.put(FakeIds.player(player), status);
        statusChanged(player);
    }

    /** Sets whether a fake player is online and whether it refuses the service. */
    public void statusOf(int player, boolean online, boolean apiDisabled) {
        statuses.put(FakeIds.player(player), new PlayerStatus(online, apiDisabled));
    }

    /** The next read of a player's status answers as now, and every read after it as given. */
    public void statusAfterOneRead(int player, boolean online, boolean apiDisabled) {
        later.put(FakeIds.player(player), new PlayerStatus(online, apiDisabled));
    }

    /** What a favourite or stream play does with its deadlines once it has the first, as a later call of it would. */
    public void onCompoundPlay(Consumer<Deadlines> action) {
        this.compound = action;
    }

    /** Sets whether a join or a leave changes the topology the fake reads out (default true). */
    public void regroupsApply(boolean applies) {
        this.regroupsApply = applies;
    }

    /** Sets the answer to a favourite's play. */
    public void favouritePlayIs(CallResult<FavouritePlay> result) {
        this.favouritePlay = result;
    }

    /** The ids of the favourites played so far. */
    public List<String> favouriteIds() {
        return List.copyOf(favouriteIds);
    }

    /** The streams played so far. */
    public List<StreamTarget> streams() {
        return List.copyOf(streams);
    }

    /** Sets the answer to a favourites read. */
    public void favouritesAre(CallResult<List<Favourite>> result) {
        this.favourites = result;
    }

    /** The volume a fake player has now. */
    public int volumeNow(int player) {
        return volumes.getOrDefault(FakeIds.player(player), DEFAULT_VOLUME);
    }

    private static final int DEFAULT_VOLUME = 20;

    /** Makes the next call of a step to one player fail, once. */
    public synchronized void failNext(Step step, int player, CallResult.Failure<?> failure) {
        failures.computeIfAbsent(step.name() + ":" + player, key -> new ArrayDeque<>()).add(failure);
    }

    /** Makes every call of a step to one player fail from now on. */
    public synchronized void failAlways(Step step, int player, CallResult.Failure<?> failure) {
        standing.put(step.name() + ":" + player, failure);
    }

    /** Forgets every failure asked for with {@code failNext} that no call has used yet. */
    public synchronized void clearFailures() {
        failures.clear();
    }

    /** Makes every call of a step fail from now on, whichever player it is to. */
    public synchronized void failAlways(Step step, CallResult.Failure<?> failure) {
        standing.put(step.name() + ":*", failure);
    }

    /** Stops every standing failure. */
    public synchronized void healAll() {
        standing.clear();
    }

    /** Queues the answers to the next topology reads. */
    public synchronized void readsAnswer(CallResult<Topology> result) {
        reads.add(result);
    }

    /** Makes calls of a step to one player wait at a gate until the test releases it. */
    public Gate hold(Step step, int player) {
        Gate gate = new Gate();
        gates.put(step.name() + ":" + player, gate);
        return gate;
    }

    /** Runs an action for every call, as soon as it is logged and before it can wait at a gate. */
    public void onCall(Consumer<String> action) {
        this.afterLogging = action;
    }

    /** The calls received so far, as text such as {@code setVolume(2,35)}. */
    public List<String> calls() {
        return calls.stream().map(Call::text).toList();
    }

    /**
     * The calls made since a snapshot of {@link #calls()} that are not one of the read-only kinds, so a background
     * read does not count and a write kind added later does.
     *
     * @param snapshot the result of {@link #calls()} taken before the request
     * @return the commands sent to a device since then
     */
    public List<String> commandsSince(List<String> snapshot) {
        return calls().stream().skip(snapshot.size())
            .filter(call -> !READ_ONLY.contains(call.substring(0, call.indexOf('(') < 0 ? call.length()
                : call.indexOf('(')))).toList();
    }

    /** Every call received so far, with its deadline. */
    public List<Call> callsWithDeadlines() {
        return List.copyOf(calls);
    }

    /** Forgets the calls received so far. */
    public void clearCalls() {
        calls.clear();
        art.reset();
    }

    /** Sets the topology and tells every listener. */
    public void publish(Topology next) {
        this.topology = next;
        listeners.forEach(listener -> listener.topologyChanged(next));
    }

    /** Sets the topology without telling anyone. */
    public void setTopology(Topology next) {
        this.topology = next;
    }

    /** Tells every listener what a player reported. */
    public void report(int player, PlayerReport report) {
        listeners.forEach(listener -> listener.playerReport(FakeIds.player(player), report));
    }

    /** Tells every listener that a change to what a player plays may have been missed. */
    public void eventsLost(int player) {
        lost(player, EventService.AV_TRANSPORT);
    }

    /** Tells every listener that a change on one of a player's services may have been missed. */
    public void lost(int player, EventService service) {
        listeners.forEach(listener -> listener.sourceLost(FakeIds.player(player), service));
    }

    /** Tells every listener that something complete was heard of one of a player's services. */
    public void heard(int player, EventService service, PlayerReport report) {
        listeners.forEach(listener -> listener.playerRead(FakeIds.player(player), service, report));
    }

    /** Tells every listener that a change of grouping may have been missed, up to a read number. */
    public void topologyLost(long readSeq) {
        listeners.forEach(listener -> listener.topologyLost(readSeq));
    }

    /** Tells every listener that a change to the favourites may have been missed. */
    public void favouritesLost() {
        listeners.forEach(DeviceListener::favouritesLost);
    }

    /** Tells every listener that a player's status changed. */
    public void statusChanged(int player) {
        listeners.forEach(listener -> listener.statusChanged(FakeIds.player(player)));
    }

    /** Tells every listener that the household changed. */
    public void householdChanged() {
        listeners.forEach(DeviceListener::householdChanged);
    }

    /** Tells every listener that the favourites changed. */
    public void favouritesChanged() {
        listeners.forEach(DeviceListener::favouritesChanged);
    }

    @Override
    CallResult<List<Favourite>> favouritesRead() {
        return favourites;
    }

    @Override
    CallResult<FavouritePlay> playedFavourite(String favouriteId, Deadlines deadlines) {
        favouriteIds.add(favouriteId);
        compound.accept(deadlines);
        return favouritePlay;
    }

    @Override
    <T> CallResult<T> run(Step step, PlayerId player, Deadline deadline, String text, Supplier<CallResult<T>> work) {
        int number = number(player);
        calls.add(new Call(text, deadline));
        afterLogging.accept(text);
        Gate gate = gates.get(step.name() + ":" + number);
        if (gate != null) {
            try {
                gate.pass();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        CallResult.Failure<T> failure = failureFor(step, number);
        return failure != null ? failure : work.get();
    }

    private synchronized <T> CallResult.Failure<T> failureFor(Step step, int number) {
        ArrayDeque<CallResult.Failure<?>> once = failures.get(step.name() + ":" + number);
        if (once != null && !once.isEmpty()) {
            return once.poll().retype();
        }
        CallResult.Failure<?> always = standing.getOrDefault(step.name() + ":" + number,
            standing.get(step.name() + ":*"));
        return always == null ? null : always.retype();
    }

    @Override
    public CallResult<Topology> readTopology(PlayerId from, Deadline deadline) {
        return run(Step.READ_TOPOLOGY, from, deadline, "readTopology(" + number(from) + ")", () -> {
            synchronized (this) {
                CallResult<Topology> scripted = reads.poll();
                if (scripted != null) {
                    return scripted;
                }
            }
            Topology known = topology;
            return known == null ? CallResult.noRoute(Step.READ_TOPOLOGY)
                : new CallResult.Ok<>(known);
        });
    }

    @Override
    public CallResult<TransportState> transportInfo(PlayerId player, Deadline deadline) {
        return run(Step.TRANSPORT_INFO, player, deadline, "transportInfo(" + number(player) + ")",
            () -> new CallResult.Ok<>(transports.getOrDefault(player, TransportState.STOPPED)));
    }

    @Override
    public CallResult<Void> play(PlayerId coordinator, Deadline deadline) {
        return run(Step.PLAY, coordinator, deadline, "play(" + number(coordinator) + ")", () -> {
            started(coordinator);
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<Void> pause(PlayerId coordinator, Deadline deadline) {
        return run(Step.PAUSE, coordinator, deadline, "pause(" + number(coordinator) + ")",
            () -> new CallResult.Ok<>(null));
    }

    @Override
    public CallResult<Void> next(PlayerId coordinator, Deadline deadline) {
        return run(Step.NEXT, coordinator, deadline, "next(" + number(coordinator) + ")",
            () -> new CallResult.Ok<>(null));
    }

    @Override
    public CallResult<Void> previous(PlayerId coordinator, Deadline deadline) {
        return run(Step.PREVIOUS, coordinator, deadline, "previous(" + number(coordinator) + ")",
            () -> new CallResult.Ok<>(null));
    }

    @Override
    public CallResult<Void> join(PlayerId player, PlayerId coordinator, Deadline deadline) {
        return run(Step.JOIN, player, deadline, "join(" + number(player) + "," + number(coordinator) + ")", () -> {
            if (regroupsApply) {
                edit(player, coordinator);
            }
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<Void> leave(PlayerId player, Deadline deadline) {
        return run(Step.LEAVE, player, deadline, "leave(" + number(player) + ")", () -> {
            if (regroupsApply) {
                edit(player, null);
            }
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, Deadlines deadlines) {
        return run(Step.PLAY, coordinator, deadlines.next(), "playFavourite(" + number(coordinator) + ")", () -> {
            favouriteIds.add(favouriteId);
            compound.accept(deadlines);
            return favouritePlay;
        });
    }

    @Override
    public CallResult<Void> playStream(PlayerId coordinator, StreamTarget stream, Deadlines deadlines) {
        return run(Step.PLAY, coordinator, deadlines.next(),
            "playStream(" + number(coordinator) + "," + stream.title() + ")", () -> {
                streams.add(stream);
                compound.accept(deadlines);
                return new CallResult.Ok<>(null);
            });
    }

    @Override
    public CallResult<Integer> volume(PlayerId player, Deadline deadline) {
        return run(Step.GET_VOLUME, player, deadline, "volume(" + number(player) + ")",
            () -> new CallResult.Ok<>(volumes.getOrDefault(player, DEFAULT_VOLUME)));
    }

    @Override
    public CallResult<Void> setVolume(PlayerId player, int volume, Deadline deadline) {
        return run(Step.SET_VOLUME, player, deadline, "setVolume(" + number(player) + "," + volume + ")", () -> {
            volumes.put(player, volume);
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<Boolean> mute(PlayerId player, Deadline deadline) {
        return run(Step.GET_MUTE, player, deadline, "mute(" + number(player) + ")",
            () -> new CallResult.Ok<>(mutes.getOrDefault(player, false)));
    }

    @Override
    public CallResult<Void> setMute(PlayerId player, boolean muted, Deadline deadline) {
        return run(Step.SET_MUTE, player, deadline, "setMute(" + number(player) + "," + muted + ")", () -> {
            mutes.put(player, muted);
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<List<Favourite>> favourites(PlayerId from, Deadline deadline) {
        return run(Step.BROWSE, from, deadline, "favourites(" + number(from) + ")", () -> favourites);
    }

    @Override
    public CallResult<String> model(PlayerId player, Deadline deadline) {
        return run(Step.DEVICE_DESCRIPTION, player, deadline, "model(" + number(player) + ")",
            () -> new CallResult.Ok<>(models.getOrDefault(player, "Model " + number(player))));
    }

    @Override
    public Optional<Topology> topology() {
        return Optional.ofNullable(topology);
    }

    @Override
    public CallResult<List<Favourite>> favourites(Deadline deadline) {
        calls.add(new Call("favourites", deadline));
        return favourites;
    }

    @Override
    public void refresh(PlayerId player, EventService service) {
        calls.add(new Call("refresh(" + number(player) + "," + service.name() + ")", null));
    }

    @Override
    public PlayerStatus status(PlayerId player) {
        statusRead.accept(player);
        PlayerStatus now = statuses.getOrDefault(player, new PlayerStatus(true, false));
        PlayerStatus next = later.remove(player);
        if (next != null) {
            statuses.put(player, next);
        }
        return now;
    }

    @Override
    public HouseholdStatus household() {
        householdRead.run();
        return household;
    }

    @Override
    public void addListener(DeviceListener listener) {
        listeners.add(listener);
    }

    /**
     * The art this fake's speakers hold, as the {@code ArtSource} the service fetches from.
     *
     * @return the art source
     */
    public FakeArt art() {
        return art;
    }

    private synchronized void edit(PlayerId player, PlayerId coordinator) {
        topology = Topologies.moved(topology, player, coordinator);
    }
}
