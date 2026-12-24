package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.NonRoom;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.room.SonosSettings;

/**
 * The night of 2026-12-24 with invented speakers: a stereo pair's first speaker ({@link #FIRST}) is away, the second
 * ({@link #SECOND}) is the room "Office" and plays the radio through the relay; then the first comes back.
 */
final class RejoinRig implements AutoCloseable {

    /** The player that plays alone and becomes the hidden one. */
    static final int SECOND = 1;
    /** The player that comes back and becomes the room. */
    static final int FIRST = 2;
    static final InetAddress SECOND_ADDRESS = InetAddress.ofLiteral("127.0.0.11");
    static final InetAddress FIRST_ADDRESS = InetAddress.ofLiteral("127.0.0.12");
    static final String ROOM = "Office";

    /** One thing done differently on the night. */
    @FunctionalInterface
    interface Act {
        void on(RejoinRig rig) throws Exception;
    }

    static final Act NOTHING = rig -> { };

    final RelayRig relay;
    private long seq;

    RejoinRig() {
        this(TestSettings.defaults());
    }

    RejoinRig(SonosSettings settings) {
        this(SonosRig.empty(settings));
    }

    RejoinRig(SonosRig rig) {
        relay = new RelayRig(rig);
        publish(apart());
    }

    /** Why rooms were left alone, as logged. */
    static List<String> reasons(LogCapture log) {
        return log.messages().stream().filter(line -> line.startsWith("A speaker rejoined")).map(line ->
            line.substring(line.indexOf("reason=") + 7)).toList();
    }

    /** The night plays out with one thing different; returns the one reason logged, with nothing sent. */
    static List<String> night(Act before, Act rejoin) throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.playsOnTheRelay();
            before.on(rig);
            rig.rig().sonos.clearCalls();
            rejoin.on(rig);
            rig.run(20);
            assertThat(rig.writes()).isEmpty();
            return reasons(log);
        }
    }

    static PlayerId id(int number) {
        return FakeIds.player(number);
    }

    static Player player(int number, String name, InetAddress address) {
        return new Player(id(number), name, new InetSocketAddress(address, 1400), 1);
    }

    /** The second speaker alone, as the room. */
    Topology apart() {
        return topology(List.of(player(SECOND, ROOM, SECOND_ADDRESS)), List.of(group(SECOND)), List.of());
    }

    /** The pair re-formed: the first speaker is the room and the second a hidden member of it. */
    Topology paired() {
        return topology(List.of(player(FIRST, ROOM, FIRST_ADDRESS)), List.of(group(FIRST)),
            List.of(hidden(SECOND, NonRoom.Kind.INVISIBLE, FIRST)));
    }

    static Group group(int... numbers) {
        List<PlayerId> members = new ArrayList<>();
        for (int number : numbers) {
            members.add(id(number));
        }
        return new Group(members.get(0), members);
    }

    static NonRoom hidden(int number, NonRoom.Kind kind, int coordinator) {
        return new NonRoom(id(number), kind, new InetSocketAddress(SECOND_ADDRESS, 1400), id(coordinator));
    }

    Topology topology(List<Player> players, List<Group> groups, List<NonRoom> hidden) {
        return new Topology(players, groups, hidden, List.of(), ++seq);
    }

    void publish(Topology topology) {
        relay.rig.sonos.publish(topology);
    }

    org.gregochr.home.sonos.testing.SonosRig rig() {
        return relay.rig;
    }

    void advance(Duration time) {
        relay.advance(time);
    }

    /** What the second speaker's rendering control says of it. */
    void rendering(int player, Integer volume, Boolean muted) {
        relay.rig.sonos.report(player, new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT,
            volume, muted, null));
    }

    void state(int player, TransportState transport, String media) {
        relay.rig.sonos.report(player, new PlayerReport(transport, media, null, null, null, null, TrackState.ABSENT,
            null, null, null));
    }

    /** The favourite is played on the room by a command, so that it is counted. */
    void play() throws Exception {
        relay.listed();
        relay.rig.sonos.favouritePlayIs(new org.gregochr.home.sonos.device.CallResult.Ok<>(
            org.gregochr.home.sonos.device.FavouritePlay.played(RelayRig.URI)));
        relay.rig.await(relay.commands.favourite("office", RelayRig.ALIAS, null, "deck"));
    }

    /** The second speaker plays the favourite through the relay, and the supervisor has seen it do so. */
    void playsOnTheRelay() throws Exception {
        rendering(SECOND, 20, false);
        play();
        relay.rig.sonos.loadedOf(SECOND, RelayRig.URI, RelayRig.TRACK);
        relay.shows(SECOND, TransportState.PLAYING, RelayRig.URI);
        relay.tick();
        relay.reportsBack(SECOND);
        relay.tick();
        relay.rig.sonos.clearCalls();
    }

    FakeStation station() {
        return relay.stations.get(0);
    }

    /** The speaker's connection to the relay ends now. */
    void connectionEnds(InetAddress from, EndReason reason) {
        List<Ending> endings = new ArrayList<>(station().endings);
        endings.add(new Ending(from, reason, relay.rig.time.ticker().getAsLong()));
        station().endings = List.copyOf(endings);
    }

    void connectionEnds() {
        connectionEnds(SECOND_ADDRESS, EndReason.CLIENT_CLOSED);
    }

    /** The pair re-forms as it did: the connection ends and the topology shows it. */
    void rejoin() {
        connectionEnds();
        publish(paired());
    }

    /** Lets the pair settle and the supervisor look, once a second as it does. */
    void run(int seconds) throws Exception {
        for (int i = 0; i < seconds; i++) {
            advance(Duration.ofSeconds(1));
            relay.tick();
        }
    }

    /** A speaker goes offline or comes back, and the service is told. */
    void online(int player, boolean online) {
        relay.rig.sonos.statusOf(player, online, false);
        relay.rig.sonos.statusChanged(player);
    }

    /** As {@link #run}, for a room whose queue would refuse the marker that waits for its commands. */
    void lookOnly(int seconds) {
        for (int i = 0; i < seconds; i++) {
            advance(Duration.ofSeconds(1));
            relay.supervisor.tick();
        }
    }

    /** The restarts that loaded something on the first speaker. */
    List<String> loads() {
        return relay.loads().stream().filter(call -> call.startsWith("load(" + FIRST + ",")).toList();
    }

    /** Every call that writes to a speaker. */
    List<String> writes() {
        return relay.rig.sonos.calls().stream().filter(call -> call.startsWith("load(")
            || call.startsWith("setVolume(") || call.startsWith("play(")).toList();
    }

    @Override
    public void close() {
        relay.close();
    }
}
