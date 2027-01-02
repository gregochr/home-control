package org.gregochr.home.sonos.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The arrangements that the provider states of more than one Sonos pact verification are made of. */
final class PactArrangements {

    private PactArrangements() {
    }

    /** A state of a room whose report passes the test. */
    static Predicate<ResourceState> room(Predicate<RoomState> test) {
        return state -> state.reported() instanceof RoomState room && test.test(room);
    }

    /** Waits until the store holds the room and it passes the test. */
    static void awaitRoom(StateStore store, String key, String what, Predicate<ResourceState> test) {
        Eventually.await(what, () -> {
            ResourceState state = store.snapshot().get("rooms/" + key);
            return state != null && test.test(state);
        });
    }

    /** Lounge and bed1 in one group, lounge coordinating, playing a radio track, all of it applied. */
    static void playingInAGroup(FakeSonos sonos, StateStore store) {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        sonos.report(1, PactHousehold.playing());
        awaitRoom(store, "lounge", "the lounge to be playing with bed1", room(lounge -> lounge.online()
            && "PLAYING".equals(lounge.playback()) && List.of("bed1", "lounge").equals(lounge.members())));
    }

    /** Lounge and bed1 each on their own, both online. */
    static void apart(FakeSonos sonos, StateStore store) {
        PactHousehold.publish(sonos, store, false, "Lounge", "Bed1");
        for (String key : new String[] {"lounge", "bed1"}) {
            awaitRoom(store, key, "the " + key + " to be alone",
                room(state -> state.online() && List.of(key).equals(state.members())));
        }
    }

    /** Makes the speakers list these favourites, and the service's rooms know them. */
    static void listed(FakeSonos sonos, RoomStates states, List<Favourite> favourites) {
        sonos.favouritesAre(new CallResult.Ok<>(favourites));
        states.favouritesLoaded(favourites);
    }

    /** Makes a fake speaker online or not, and waits until its room says so. */
    static void online(FakeSonos sonos, StateStore store, int player, String key, boolean online) {
        sonos.statusOf(player, online, false);
        sonos.statusChanged(player);
        awaitRoom(store, key, "the " + key + " to be " + (online ? "online" : "offline"),
            room(state -> state.online() == online));
    }

    /** The next play on the first fake speaker is refused, as a signed-out music service's is. */
    static void refuseNextPlayAsUnplayable(FakeSonos sonos) {
        sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.SET_URI));
    }

    /**
     * Lounge and bed1 as one group playing the listed favourite radio_one, neither muted, the household online and no
     * command pending, all of it applied.
     */
    static void favouriteInAGroup(FakeSonos sonos, RoomStates states, StateStore store) {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        listed(sonos, states, PactHousehold.favourites());
        sonos.report(1, PactHousehold.playingFavourite());
        sonos.report(2, PactHousehold.followingTheFirst());
        for (String key : new String[] {"lounge", "bed1"}) {
            awaitRoom(store, key, "the " + key + " to play radio_one with the group, unmuted", state ->
                state.pendingCommandId() == null && room(reported -> reported.online()
                    && "PLAYING".equals(reported.playback()) && "radio_one".equals(reported.favourite())
                    && Boolean.FALSE.equals(reported.muted())
                    && List.of("bed1", "lounge").equals(reported.members())).test(state));
        }
    }

    /** A radio station of the given title. */
    static Favourite radio(String id, String title) {
        return new Favourite(id, title, FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:s3?sid=279&flags=8292&sn=1", "<DIDL/>", "object.item.audioItem.audioBroadcast");
    }

    /** The message of a snapshot of the service's whole state. */
    static String snapshot(EventCodec codec, StateStore store) throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> { }, EventProbe.snapshot()));
    }

    /** A volume command of the client that has succeeded, and its id under the name the pacts ask for. */
    static Map<String, Object> succeededCommand(MockMvc mvc, FakeSonos sonos, StateStore store, String client)
            throws Exception {
        playingInAGroup(sonos, store);
        String id = accept(mvc, client, put("/v1/rooms/lounge/volume").contentType("application/json")
            .content("{\"volume\":20}"));
        Eventually.await("the command to succeed", () -> statusOf(mvc, id).equals("succeeded"));
        return Map.of("commandId", id);
    }

    /** Sends a command of the client, which the service answers with 202, and returns the command's id. */
    static String accept(MockMvc mvc, String client, MockHttpServletRequestBuilder request) throws Exception {
        MvcResult accepted = mvc.perform(request.header("X-Client-Id", client)).andExpect(status().isAccepted())
            .andReturn();
        return JsonPath.read(accepted.getResponse().getContentAsString(), "$.commandId");
    }

    /** The status of a command, read from the service. */
    static String statusOf(MockMvc mvc, String id) {
        try {
            return JsonPath.read(mvc.perform(get("/v1/commands/" + id)).andReturn().getResponse()
                .getContentAsString(), "$.status");
        } catch (Exception e) {
            throw new IllegalStateException("The read of command " + id + " failed", e);
        }
    }
}
