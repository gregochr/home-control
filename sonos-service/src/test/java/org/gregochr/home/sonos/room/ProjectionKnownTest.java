package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.testing.TestSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The household's members, by what discovery and each player's status say. */
class ProjectionKnownTest {

    private static final PlayerStatus USABLE = new PlayerStatus(true, false);
    private static final PlayerStatus OFFLINE = new PlayerStatus(Known.of(false), Known.unknown());
    private static final PlayerStatus REFUSING = new PlayerStatus(true, true);
    private static final PlayerStatus UNTRIED = PlayerStatus.UNCONTACTED;
    private static final PlayerStatus ONCE_USABLE = new PlayerStatus(new Known<>(false, true), Known.of(false));
    private static final PlayerStatus ONLINE_UNTRIED = new PlayerStatus(Known.of(true), Known.unknown());

    private static HomeState home(List<PlayerStatus> players, String chosen, boolean searched,
            boolean favouritesKnown, boolean topologyLost) {
        HouseholdStatus household = new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN, List.of(), chosen, 0,
            Known.of(false), false, searched);
        return StateProjector.home(Catalogue.EMPTY, household, players, "off", favouritesKnown, topologyLost);
    }

    private static Stream<Arguments> households() {
        return Stream.of(
            Arguments.of("searched, nothing to follow", null, null, true, true, false,
                List.of("apiDisabled", "id", "unresolved")),
            Arguments.of("searched, a household but no topology", null, "h", true, true, false,
                List.of("apiDisabled", "id", "online", "playersFound", "unresolved")),
            Arguments.of("not yet searched", null, null, false, true, false,
                List.of("apiDisabled", "discovery", "id", "online", "playersFound", "unresolved")),
            Arguments.of("a topology, no household chosen", List.of(USABLE), null, true, true, false,
                List.of("id")),
            Arguments.of("all heard", List.of(USABLE), "h", true, true, false, List.of()),
            Arguments.of("a change of grouping missed", List.of(USABLE), "h", true, true, true,
                List.of("playersFound", "unresolved")),
            Arguments.of("favourites not heard", List.of(USABLE), "h", true, false, false, List.of("unresolved")));
    }

    @Test
    void howTheSpeakersWereFoundIsSaidOnceAnyHaveBeenWhetherTheSearchHasEndedOrNot() {
        assertThat(home(List.of(USABLE), "h", false, true, false).unknown().names()).doesNotContain("discovery");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("households")
    void whatIsNamedUnknown(String name, List<PlayerStatus> players, String chosen, boolean searched,
            boolean favouritesKnown, boolean topologyLost, List<String> unknown) {
        assertThat(home(players, chosen, searched, favouritesKnown, topologyLost).unknown().names())
            .containsExactlyElementsOf(unknown);
    }

    private static Stream<Arguments> players() {
        return Stream.of(
            // players, online, online said, apiDisabled, apiDisabled said
            Arguments.of(List.of(), false, true, false, true),
            Arguments.of(List.of(USABLE), true, true, false, true),
            Arguments.of(List.of(UNTRIED, USABLE), true, true, false, false),
            Arguments.of(List.of(OFFLINE, OFFLINE), false, true, false, false),
            Arguments.of(List.of(OFFLINE, USABLE), true, true, false, true),
            Arguments.of(List.of(OFFLINE, UNTRIED), false, false, false, false),
            Arguments.of(List.of(REFUSING, OFFLINE), false, true, true, true),
            Arguments.of(List.of(REFUSING, UNTRIED), false, false, true, true),
            Arguments.of(List.of(USABLE, ONLINE_UNTRIED), true, true, false, false),
            Arguments.of(List.of(ONCE_USABLE), true, false, false, true),
            Arguments.of(List.of(ONCE_USABLE, OFFLINE), true, false, false, true),
            Arguments.of(List.of(USABLE, ONCE_USABLE), true, true, false, true));
    }

    @ParameterizedTest
    @MethodSource("players")
    void theHouseholdIsSaidOnlyWhenEnoughOfItsPlayersAre(List<PlayerStatus> players, boolean online,
            boolean onlineSaid, boolean apiDisabled, boolean apiSaid) {
        HomeState home = home(players, "h", true, true, false);

        assertThat(home.online()).isEqualTo(online);
        assertThat(!home.unknown().names().contains("online")).isEqualTo(onlineSaid);
        assertThat(home.apiDisabled()).isEqualTo(apiDisabled);
        assertThat(!home.unknown().names().contains("apiDisabled")).isEqualTo(apiSaid);
    }

    @Test
    void aRoomWithNoTopologyDoesNotSayHowItIsGrouped() {
        Catalogue.RoomEntry room = new Catalogue.RoomEntry(ResourceKey.of("room_1"), "id", FakeIds.player(1),
            "Room 1", null, 50, false, false);
        RoomState state = StateProjector.room(room,
            new StateProjector.View(Catalogue.EMPTY, null, Map.of(), Map.of(), new SentAddresses(Set::of), true,
                false, uri -> 0),
            USABLE, USABLE,
            StateProjector.Lookups.with(ArtIds.random(TestSettings.defaults().artRules())));

        assertThat(state.unknown().names()).contains("coordinator", "members");
    }

    @Test
    void aRoomFollowingASpeakerWithNoRoomOfItsOwnDoesNotStandByWhatItPlaysWhileTheGroupingIsNotKnown() {
        RoomState state = StateProjector.room(ROOM, followingUnkeyed(true), USABLE, USABLE,
            StateProjector.Lookups.with(new ArtIds(new byte[32])));

        assertThat(state.unknown().names()).contains("playback", "source");
    }

    private static final Catalogue.RoomEntry ROOM = new Catalogue.RoomEntry(ResourceKey.of("room_2"), "id",
        FakeIds.player(2), "Room 2", null, 50, false, false);

    /** Player 2 in a group whose coordinator, player 1, the catalogue has no room for. */
    private static StateProjector.View followingUnkeyed(boolean topologyLost) {
        Catalogue catalogue = new Catalogue(List.of(ROOM), List.of(), List.of(), List.of());
        PlayerParts playing = new PlayerParts(TransportState.PLAYING, "x-rincon-mp3radio://radio.invalid/one",
            SourceKind.RADIO, null, null, null, null, null, null, null, false, false, PlayerParts.EMPTY.heard());
        return new StateProjector.View(catalogue, Topologies.grouped(1, 1, 2),
            Map.of(FakeIds.player(1), playing), Map.of(), new SentAddresses(Set::of), true, topologyLost, uri -> 0);
    }
}
