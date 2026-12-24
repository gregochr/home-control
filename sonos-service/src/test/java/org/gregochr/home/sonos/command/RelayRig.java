package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.OutcomeStore;
import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RoomLookup;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.Marker;
import org.gregochr.home.sonos.testing.SonosRig;

/**
 * A rig with the relay: real queues, the supervisor, fake stations and one radio favourite. A test drives the
 * supervisor by calling {@link #tick()}; what the supervisor runs aside (a learning read with its verdict, a wait for
 * audio) runs inside the tick unless a test holds it back.
 */
final class RelayRig implements AutoCloseable {

    static final String FAVOURITE = "FV:2/1";
    static final String ALIAS = "radio_one";
    static final String URI = "x-sonosapi-stream:s1?sid=254";
    static final String OTHER = "FV:2/2";
    static final String OTHER_URI = "x-sonosapi-stream:s2?sid=254";
    static final String TRACK = "aac://" + "https://stream.example.com/one?token=SECRET";
    static final String OTHER_TRACK = "aac://" + "https://stream.example.com/two";

    final SonosRig rig;
    final List<FakeStation> stations = new CopyOnWriteArrayList<>();
    final RelayDirectory directory;
    final CommandCounts counts;
    final RelayPlays plays;
    final SonosCommands commands;
    final RelaySupervisor supervisor;
    /** Verdicts wait here when a test holds them back. */
    final List<Runnable> judges = new CopyOnWriteArrayList<>();
    boolean judgeAtOnce = true;
    /** Says a ramp covers any room the supervisor asks about, on top of what the queues say. */
    volatile boolean ramp;
    /** What a new station does before the supervisor first asks it anything. */
    Consumer<FakeStation> onNewStation = station -> { };

    RelayRig(SonosRig rig) {
        this(rig, true);
    }

    /** A rig whose relay is switched on, or left off as with {@code sonos.relay.enabled: false}. */
    RelayRig(SonosRig rig, boolean on) {
        this(rig, on, true);
    }

    /** A rig that, unless listed, has not yet read the household's favourites. */
    RelayRig(SonosRig rig, boolean on, boolean listed) {
        this.rig = rig;
        this.directory = new RelayDirectory(rig.time.ticker(), address -> {
            FakeStation station = new FakeStation(address);
            onNewStation.accept(station);
            stations.add(station);
            return station;
        }, () -> Optional.of(InetAddress.getLoopbackAddress()), 8791);
        this.counts = new CommandCounts(rig.sonos);
        this.plays = new RelayPlays(directory, counts, rig.time.ticker());
        this.commands = new SonosCommands(new RoomLookup(rig.states), rig.sonos, rig.queues, rig.settings,
            () -> { }, new RampIntake(new RampWindow(rig.clock, Duration.ofHours(1), Duration.ofHours(4))), counts);
        this.supervisor = new RelaySupervisor(new RelaySupervisor.Parts(directory, plays, counts,
            withRamp(new QueuedReloads(rig.queues)), rig.sonos, rig.states, rig.relayHook.windows), task -> {
                if (judgeAtOnce) {
                    task.run();
                } else {
                    judges.add(task);
                }
            }, rig.time.ticker());
        rig.sonos.addListener(supervisor.listener());
        rig.relayHook.use(plays);
        if (on) {
            directory.switchOn();
        }
        if (listed) {
            rig.states.favouritesLoaded(favourites(URI));
        }
    }

    private ReloadQueue withRamp(ReloadQueue real) {
        return new ReloadQueue() {
            @Override
            public Optional<CommandId> enqueue(ResourceId room, ReloadSpec spec) {
                return real.enqueue(room, spec);
            }

            @Override
            public boolean rampCovers(Catalogue catalogue, Collection<PlayerId> players) {
                return ramp || real.rampCovers(catalogue, players);
            }
        };
    }

    static List<Favourite> favourites(String uri) {
        return List.of(radio(FAVOURITE, "Radio One", uri), radio(OTHER, "Radio Two", OTHER_URI));
    }

    static Favourite radio(String id, String name, String uri) {
        return new Favourite(id, name, FavouriteType.INSTANT_PLAY, uri, "<DIDL/>",
            "object.item.audioItem.audioBroadcast");
    }

    /** What a relay address says after {@code /radio/} for the favourite as listed. */
    static String named() {
        return id() + "-" + RelayKeys.listed().version();
    }

    static String id() {
        return FavouriteIds.of(FAVOURITE);
    }

    /** The speakers' browse lists the two favourites too. */
    void listed() {
        rig.sonos.favouritesAre(new CallResult.Ok<>(favourites(URI)));
    }

    FavouriteSpec spec() {
        return new FavouriteSpec(ALIAS, id(), null, null);
    }

    /** The player reports, and reads back, that it is loaded with the URI in the state. */
    void shows(int player, TransportState transport, String mediaUri) {
        rig.sonos.transportOf(player, transport);
        rig.sonos.loadedOf(player, mediaUri, rig.sonos.trackNow(player));
        rig.sonos.report(player, new PlayerReport(transport, mediaUri, SourceKind.RADIO, null, null, null,
            TrackState.ABSENT, null, null, null));
    }

    /** The speaker's direct read reports this track address. */
    void reportsTrack(int player, String trackUri) {
        rig.sonos.loadedOf(player, rig.sonos.mediaNow(player), trackUri);
    }

    /** The speaker reports what the fake has it loaded with, as its event would after a load. */
    void reportsBack(int player) {
        shows(player, rig.sonos.transportNow(player), rig.sonos.mediaNow(player));
    }

    /** Plays the favourite through the service and lets the speaker report it, playing directly. */
    void playsDirectly(int player) throws Exception {
        listed();
        rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(URI)));
        rig.runQueued(player, spec());
        rig.sonos.loadedOf(player, URI, TRACK);
        shows(player, TransportState.PLAYING, URI);
    }

    /** Does something while the next new station is being judged, after its address has been read. */
    void duringVerdict(Runnable action) {
        onNewStation = station -> station.onAwaitVerdict(action);
    }

    /** Runs what was held back, and holds nothing back from then on. */
    void releaseJudges() {
        judgeAtOnce = true;
        judges.forEach(Runnable::run);
        judges.clear();
    }

    void tick() throws Exception {
        supervisor.tick();
        settle();
    }

    /** Waits for every queued command, a reload included, to be final. */
    void settle() throws Exception {
        for (Catalogue.RoomEntry room : rig.states.catalogue().rooms()) {
            rig.await(rig.queues.enqueue(room.resource(), new Marker(), "marker"));
        }
    }

    /** The outcomes of the service's own reloads, newest first. */
    List<CommandStatus> reloads() {
        return rig.queues.outcomes().recent(null, ReloadSpec.CLIENT, 100).stream()
            .map(OutcomeStore.Listed::status).toList();
    }

    /** The load calls the speakers received. */
    List<String> loads() {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("load(")).toList();
    }

    /** Learns the station and moves the room to the relay. */
    void moved(int player) throws Exception {
        playsDirectly(player);
        tick();
        reportsBack(player);
    }

    RoomState reported(int player) {
        return (RoomState) rig.store.get(rig.room(player)).reported();
    }

    String relayUri() {
        return "x-rincon-mp3radio://127.0.0.1:8791/radio/" + named();
    }

    void advance(Duration time) {
        rig.scheduler.advance(time);
    }

    @Override
    public void close() {
        rig.close();
    }
}
