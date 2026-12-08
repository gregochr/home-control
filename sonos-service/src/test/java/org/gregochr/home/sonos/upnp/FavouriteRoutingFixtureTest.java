package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteRouting;
import org.gregochr.home.sonos.device.FavouriteRouting.Route;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.testing.Fixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The route of every row of the favourites fixture, and of the shapes the fixture does not hold. */
class FavouriteRoutingFixtureTest {

    private static Favourite row(String title) throws Exception {
        return BrowseParser.parse(Map.of("Result", Fixtures.text("browse/favourites-all.xml"),
            "NumberReturned", "19", "TotalMatches", "19")).favourites().stream()
            .filter(favourite -> favourite.title().equals(title)).findFirst().orElseThrow();
    }

    static Stream<Arguments> direct() {
        return Stream.of("1", "2", "4", "5", "6", "7", "8", "19").map(n -> Arguments.of(
            n.equals("19") ? "Favourite 19 & < ]]>" : "Favourite " + n));
    }

    static Stream<Arguments> queued() {
        return Stream.of("9", "10", "11", "12", "13", "14").map(n -> Arguments.of("Favourite " + n));
    }

    static Stream<Arguments> none() {
        return Stream.of("15", "17", "18").map(n -> Arguments.of("Favourite " + n));
    }

    @ParameterizedTest
    @MethodSource("direct")
    void aDirectSchemeLoadsTheUriWithItsMetadataVerbatim(String title) throws Exception {
        Favourite favourite = row(title);

        Route route = FavouriteRouting.of(favourite);

        assertThat(route).isEqualTo(new Route.Direct(favourite.uri(), favourite.metadata()));
        assertThat(route.toString()).isEqualTo("Direct");
        assertThat(favourite.playable()).isTrue();
    }

    @Test
    void aSchemeThatOnlyStartsLikeADirectOneIsNotDirect() throws Exception {
        assertThat(FavouriteRouting.of(row("Favourite 3"))).isInstanceOf(Route.Direct.class);
        assertThat(FavouriteRouting.of(row("Favourite 12"))).isInstanceOf(Route.Queued.class);
    }

    @ParameterizedTest
    @MethodSource("queued")
    void aContainerSchemeGoesThroughTheQueue(String title) throws Exception {
        Favourite favourite = row(title);

        Route route = FavouriteRouting.of(favourite);

        assertThat(route).isEqualTo(new Route.Queued(favourite.uri(), favourite.metadata()));
        assertThat(route.toString()).isEqualTo("Queued");
        assertThat(favourite.playable()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("none")
    void anUnknownSchemeAShortcutAndABroadcastWithNoUriHaveNoRoute(String title) throws Exception {
        Favourite favourite = row(title);

        assertThat(FavouriteRouting.of(favourite)).isEqualTo(new Route.None());
        assertThat(favourite.playable()).isFalse();
    }

    @Test
    void aContainerWithNoUriIsQueuedFromTheItemIdOfItsMetadata() throws Exception {
        Favourite favourite = row("Favourite 16");

        assertThat(favourite.uri()).isNull();
        assertThat(FavouriteRouting.of(favourite))
            .isEqualTo(new Route.Queued("x-rincon-cpcontainer:0000000000000000", favourite.metadata()));
        assertThat(favourite.playable()).isTrue();
    }

    @Test
    void aContainerWithNoUriAndNoItemIdHasNoRoute() throws Exception {
        Favourite favourite = new Favourite("FV:2/1", "t", FavouriteType.INSTANT_PLAY, null, "m",
            "object.container.playlistContainer", " ");

        assertThat(FavouriteRouting.of(favourite)).isEqualTo(new Route.None());
        assertThat(FavouriteRouting.of(new Favourite("FV:2/1", "t", FavouriteType.INSTANT_PLAY, "",
            "m", "object.container.playlistContainer", "x"))).isInstanceOf(Route.Queued.class);
        assertThat(FavouriteRouting.of(new Favourite("FV:2/1", "t", FavouriteType.INSTANT_PLAY, null, "m",
            "object.container.playlistContainer", null))).isEqualTo(new Route.None());
    }

    @Test
    void aFavouriteWhoseMetadataCannotBeReadHasNoRoute() {
        Favourite unreadable = new Favourite("FV:2/1", "t", FavouriteType.INSTANT_PLAY,
            "aac://stream.example.com/a", "m", null);

        assertThat(FavouriteRouting.of(unreadable)).isEqualTo(new Route.None());
        assertThat(unreadable.unplayableReason()).contains(Favourite.UNREADABLE_METADATA);
    }

    @Test
    void aUriWithNoSchemeHasNoRoute() {
        Favourite bare = new Favourite("FV:2/1", "t", FavouriteType.INSTANT_PLAY, "no-colon", null, null);

        assertThat(FavouriteRouting.of(bare)).isEqualTo(new Route.None());
    }
}
