package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

import com.jayway.jsonpath.JsonPath;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;

/** The household and the speaker reports the Sonos pact's provider states are made of. */
final class PactHousehold {

    /** The family of commands that write a room's volume. */
    static final CommandFamily VOLUME = SonosKinds.VOLUME;
    /** The id liminal's pact names for a ramp; the pact matches it by shape. */
    static final String RAMP_ID = new java.util.UUID(0x4000L, 0x8000000000000042L).toString();

    private PactHousehold() {
    }

    /**
     * A room's resource.
     *
     * @param key the room's key, such as {@code lounge}
     * @return the resource
     */
    static ResourceId room(String key) {
        return new ResourceId(SonosKinds.SERVICE, SonosKinds.ROOMS, ResourceKey.of(key));
    }

    /**
     * Publishes the named rooms on fake players 1, 2, and so on, as a topology newer than the fake's current one (an
     * older one is ignored by the service), and waits until the service has applied it: every room has its state.
     *
     * @param sonos the fake household
     * @param store the service's state store
     * @param grouped whether all rooms are one group, the first coordinating, or each is alone
     * @param names the room names, in player order
     */
    static void publish(FakeSonos sonos, StateStore store, boolean grouped, String... names) {
        publishGroupOf(sonos, store, grouped ? names.length : 1, names);
    }

    /**
     * Publishes the named rooms like {@link #publish}, with the first {@code groupSize} of them one group, the first
     * coordinating, and every other room alone.
     *
     * @param sonos the fake household
     * @param store the service's state store
     * @param groupSize how many of the first rooms are one group
     * @param names the room names, in player order
     */
    static void publishGroupOf(FakeSonos sonos, StateStore store, int groupSize, String... names) {
        long newer = sonos.topology().map(Topology::readSeq).orElse(0L) + 1;
        sonos.publish(of(newer, groupSize, names));
        Eventually.await("the household to be applied", () -> Arrays.stream(names)
            .allMatch(name -> store.snapshot()
                .containsKey("rooms/" + name.toLowerCase(Locale.ROOT).replace(' ', '_'))));
    }

    /**
     * Publishes the named rooms on fake players 1, 2, and so on, all alone, as a topology newer than the fake's
     * current one, without waiting for the service to apply it: some of the names make no key (two the same, or none
     * at all), so the rooms to wait for are the caller's to say.
     *
     * @param sonos the fake household
     * @param names the room names, in player order
     */
    static void publishWithoutWaiting(FakeSonos sonos, String... names) {
        long newer = sonos.topology().map(Topology::readSeq).orElse(0L) + 1;
        sonos.publish(of(newer, 1, names));
    }

    /**
     * Publishes a household in which the visible rooms (fake players 1, 2, and so on) are as given, and the next
     * fake player is a portable that has fallen asleep: it left the topology with the reason {@code sleeping}. Any
     * room the service knew before and that is not named is gone. The service must already know the sleeper, as it
     * only keeps a sleeping portable it has seen.
     *
     * @param sonos the fake household
     * @param store the service's state store
     * @param groupSize how many of the first visible rooms are one group, the first coordinating
     * @param sleeperKey the sleeping room's key, such as {@code guest_room}
     * @param visible the names of the rooms still visible, in player order
     */
    static void publishWithASleeper(FakeSonos sonos, StateStore store, int groupSize, String sleeperKey,
            String... visible) {
        Topology visibleOnly = of(0, groupSize, visible);
        long newer = sonos.topology().map(Topology::readSeq).orElse(0L) + 1;
        sonos.publish(new Topology(visibleOnly.players(), visibleOnly.groups(), List.of(),
            List.of(new VanishedDevice(FakeIds.player(visible.length + 1), VanishedDevice.SLEEPING_REASON)), newer));
        Eventually.await("the sleeper to be applied", () -> store.snapshot().containsKey("rooms/" + sleeperKey)
            && offline().test(store.snapshot().get("rooms/" + sleeperKey)));
    }

    private static Topology of(long readSeq, int groupSize, String... names) {
        List<Player> players = new ArrayList<>();
        List<PlayerId> ids = new ArrayList<>();
        for (int index = 0; index < names.length; index++) {
            PlayerId id = FakeIds.player(index + 1);
            ids.add(id);
            players.add(new Player(id, names[index],
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 1400), 1));
        }
        List<Group> groups = new ArrayList<>();
        groups.add(new Group(ids.get(0), List.copyOf(ids.subList(0, groupSize))));
        ids.subList(groupSize, ids.size()).forEach(id -> groups.add(new Group(id, List.of(id))));
        return new Topology(players, groups, List.of(), List.of(), readSeq);
    }

    /** A state that says the room has gone. */
    static Predicate<ResourceState> gone() {
        return state -> state.reported() instanceof GoneState gone && gone.gone();
    }

    /** A state that says the household or room is offline. */
    static Predicate<ResourceState> offline() {
        return state -> state.reported() instanceof ReportsOnline home && !home.online();
    }

    /** A state of a room that shows the title of a stream the service started. */
    static Predicate<ResourceState> streaming() {
        return state -> state.reported() instanceof RoomState room && room.streamTitle() != null;
    }

    /** A state of a room that names the favourite it is loaded with. */
    static Predicate<ResourceState> favourite() {
        return state -> state.reported() instanceof RoomState room && room.favourite() != null;
    }

    /** A state of a room that names the music item it is loaded with. */
    static Predicate<ResourceState> item() {
        return state -> state.reported() instanceof RoomState room && room.item() != null;
    }

    /**
     * What a speaker reports when its queue was filled from an album.
     *
     * @return the report
     */
    static PlayerReport playingItem() {
        return new PlayerReport(TransportState.PLAYING, "x-rincon-queue:RINCON_00000000000101400#0",
            SourceKind.QUEUE, null, null, null, TrackState.ABSENT, 20, false, false, null,
            "x-rincon-cpcontainer:1004206calbum%3a1234567890?sid=204&flags=8300&sn=1");
    }

    /**
     * What a speaker reports while it plays a station by its number: the address it has made of the one it was sent.
     *
     * @return the report
     */
    static PlayerReport playingStation() {
        return new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:global_svc_374?sid=279&flags=40&sn=1",
            SourceKind.RADIO, null, null, null, TrackState.ABSENT, 20, false, false, null, null);
    }

    /** A state of a room that is reported muted and has an unmute pending (desired unmuted). */
    static Predicate<ResourceState> mutedWithPendingUnmute() {
        return state -> state.reported() instanceof RoomState room && Boolean.TRUE.equals(room.muted())
            && state.desired() != null && state.desired().containsKey("mute");
    }

    /** Waits until the store has the room reported muted. */
    static void awaitMuted(StateStore store) {
        Eventually.await("the room to be reported muted", () -> {
            ResourceState state = store.snapshot().get("rooms/lounge");
            return state != null && state.reported() instanceof RoomState room && Boolean.TRUE.equals(room.muted());
        });
    }

    /** A stream has no track, which Pact cannot say: the service's own bytes must not have one. */
    static void assertNoTrack(String json) {
        Map<String, Object> reported = JsonPath.read(json, "$.data.reported");
        assertThat(reported.get("track")).as("a stream has no track").isNull();
    }

    /**
     * What a speaker that plays a radio track reports.
     *
     * @return the report
     */
    static PlayerReport playing() {
        return new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, null, null, null,
            new TrackState.Present(new Track("Track A", "Artist A", "Album A")), 20, false, false);
    }

    /**
     * What a speaker reports when it has been muted and says nothing else.
     *
     * @return the report
     */
    static PlayerReport muted() {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, null, true, null);
    }

    /**
     * What a speaker reports when it is loaded with a station the favourites list holds under other flags: the
     * list says {@code flags=8292}, the speaker {@code flags=40}.
     *
     * @return the report
     */
    static Favourite instantPlay(String id, String name, String uri) {
        return new Favourite(id, name, FavouriteType.INSTANT_PLAY, uri, "<DIDL/>",
            "object.item.audioItem.audioBroadcast");
    }

    /**
     * Makes the speakers report two households, the first chosen, with five players in it.
     *
     * @param sonos the fake speakers
     */
    static void twoHouseholds(FakeSonos sonos) {
        String first = HouseholdIds.hashed(FakeIds.HOUSEHOLD_1);
        sonos.household(new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN,
            List.of(first, HouseholdIds.hashed(FakeIds.HOUSEHOLD_2)), first, 5, false, false));
    }

    /**
     * The room plays a track at another volume than {@link #playing()}, so that a report of it changes the room's
     * state.
     *
     * @return the report
     */
    static PlayerReport playingLouder() {
        return new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, null, null, null,
            new TrackState.Present(new Track("Track A", "Artist A", "Album A")), 25, false, false);
    }

    static PlayerReport playingFavourite() {
        return new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:s12345?sid=279&flags=40&sn=1",
            SourceKind.RADIO, null, null, null, TrackState.ABSENT, 20, false, false);
    }

    /**
     * The favourites list holds one favourite, whose address carries other flags than the speaker reports.
     *
     * @return the favourites
     */
    static List<Favourite> favourites() {
        return List.of(new Favourite("FV:2/1", "Radio One", FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:s12345?sid=279&flags=8292&sn=1", "<DIDL/>", "object.item.audioItem.audioBroadcast"));
    }

    /**
     * What a speaker that plays a stream started through the service reports: no track, only the stream's address.
     *
     * @param uri the address the service started
     * @return the report
     */
    static PlayerReport playingStream(String uri) {
        return new PlayerReport(TransportState.PLAYING, uri, SourceKind.STREAM, null, null, null, TrackState.ABSENT,
            20, false, false);
    }

    /**
     * A speaker that no longer answers.
     *
     * @param step the call that finds out
     * @return the failure
     */
    static CallResult.Failure<?> silent(Step step) {
        return new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, step);
    }
}
