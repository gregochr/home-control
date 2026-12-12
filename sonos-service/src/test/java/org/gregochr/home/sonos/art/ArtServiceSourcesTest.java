package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Which speaker the art service asks, and what it does when that speaker has gone, over the real assembler. */
class ArtServiceSourcesTest {

    private static final String ART = "/getaa?s=1&u=lounge";

    private ArtRig rig;

    @BeforeEach
    void start() {
        rig = new ArtRig(ArtRig.limits(), Topologies.of(1, 1, 2, 3, 4, 5));
    }

    private static Problem problem(ArtOutcome outcome) {
        assertThat(outcome).isInstanceOf(ArtOutcome.Failed.class);
        return ((ArtOutcome.Failed) outcome).problem();
    }

    private static void assertProblem(ArtOutcome outcome, ProblemType type) {
        assertThat(problem(outcome).type()).isEqualTo(type);
    }

    @Test
    void aSourceThatHasGoneIsAskedAgainOnceAndThenIsOfflineAndNeverCached() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, new ArtResult.SourceGone());

        assertProblem(rig.room(1), ProblemType.DEVICE_OFFLINE);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(2);
        assertProblem(rig.room(1), ProblemType.DEVICE_OFFLINE);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(4);
    }

    @Test
    void aFavouritesSourceThatLeftIsChosenAgainFromAFreshReadAndTheOtherPlayerAnswers() {
        String key = rig.favourite("Radio One", ART);
        int lowest = lowestHashed(1, 2, 3, 4, 5);
        int next = lowestHashed(excluding(lowest));
        rig.sonos.art().sequence(lowest, new ArtResult.SourceGone());
        rig.sonos.art().of(next, ArtRig.PNG);
        // The lowest player leaves the household while the first fetch is under way.
        rig.sonos.art().beforeAnswering(lowest, () -> rig.sonos.publish(Topologies.of(2, excluding(lowest))));

        assertThat(rig.art.favourite(key, ArtRig.ANY)).isInstanceOf(ArtOutcome.Served.class);

        assertThat(rig.sonos.art().fetches(lowest)).isEqualTo(1);
        assertThat(rig.sonos.art().fetches(next)).isEqualTo(1);
    }

    @Test
    void aSourceThatIsStillGoneAfterTheFreshReadIs503AndNothingIsAskedAThirdTime() {
        String key = rig.favourite("Radio One", ART);
        int lowest = lowestHashed(1, 2, 3, 4, 5);
        rig.sonos.art().of(lowest, new ArtResult.SourceGone());

        assertProblem(rig.art.favourite(key, ArtRig.ANY), ProblemType.DEVICE_OFFLINE);

        assertThat(rig.sonos.art().fetches(lowest)).isEqualTo(2);
    }

    @Test
    void aRoomThatLeavesWhileItsFetchIsUnderWayIsUnknownOnTheFreshRead() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, new ArtResult.SourceGone());
        rig.sonos.art().beforeAnswering(1, () -> rig.sonos.publish(Topologies.of(2, 2, 3, 4, 5)));

        ArtOutcome outcome = rig.room(1);

        assertThat(outcome).isInstanceOf(ArtOutcome.Failed.class);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(1);
    }

    @Test
    void aFavouriteThatLeavesWhileItsFetchIsUnderWayIsUnknownOnTheFreshRead() {
        String key = rig.favourite("Radio One", ART);
        int lowest = lowestHashed(1, 2, 3, 4, 5);
        rig.sonos.art().of(lowest, new ArtResult.SourceGone());
        rig.sonos.art().beforeAnswering(lowest, () -> rig.states.favouritesLoaded(List.of()));

        assertProblem(rig.art.favourite(key, ArtRig.ANY), ProblemType.UNKNOWN_RESOURCE);

        assertThat(rig.sonos.art().fetches(lowest)).isEqualTo(1);
    }

    @Test
    void aGroupMembersRoomIsServedTheCoordinatorsArt() {
        rig.sonos.publish(Topologies.grouped(2, 1, 2));
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);

        assertThat(rig.art.room("room_2", ArtRig.ANY)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(1);
        assertThat(rig.sonos.art().fetches(2)).isZero();
    }

    @Test
    void aFavouritesRelativeArtIsAskedOfTheLowestHashedOnlinePlayer() {
        String key = rig.favourite("Radio One", ART);
        int lowest = lowestHashed(1, 2, 3, 4, 5);
        rig.sonos.art().of(lowest, ArtRig.JPEG);

        assertThat(rig.art.favourite(key, ArtRig.ANY)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.sonos.art().fetches(lowest)).isEqualTo(1);

        rig.sonos.statusOf(lowest, false, false);
        rig.ticker.advance(Duration.ofMinutes(11));
        int next = lowestHashed(excluding(lowest));
        rig.sonos.art().of(next, ArtRig.JPEG);
        rig.art.favourite(key, ArtRig.ANY);
        assertThat(rig.sonos.art().fetches(next)).isEqualTo(1);
    }

    @Test
    void aFavouriteWithNoOnlinePlayerIs503Offline() {
        String key = rig.favourite("Radio One", ART);
        for (int player = 1; player <= 5; player++) {
            rig.sonos.statusOf(player, false, false);
        }

        assertProblem(rig.art.favourite(key, ArtRig.ANY), ProblemType.DEVICE_OFFLINE);
    }

    @Test
    void eachOfSeveralFavouritesIsServedItsOwnArt() {
        rig.states.favouritesLoaded(List.of(
            new Favourite("FV:1", "Radio One", FavouriteType.INSTANT_PLAY, "x-test:one", "<DIDL/>", "object.item", null,
                "/getaa?s=1&u=one"),
            new Favourite("FV:2", "Radio Two", FavouriteType.INSTANT_PLAY, "x-test:two", "<DIDL/>", "object.item", null,
                "/getaa?s=2&u=two")));
        String second = rig.states.catalogue().favourites().get(1).key().value();
        rig.sonos.art().of(lowestHashed(1, 2, 3, 4, 5), ArtRig.JPEG);

        ArtOutcome outcome = rig.art.favourite(second, ArtRig.ANY);

        assertThat(outcome).isEqualTo(new ArtOutcome.Served(ImageType.JPEG, ArtRig.JPEG.bytes(),
            rig.states.catalogue().favourites().get(1).art()));
        assertThat(rig.sonos.art().paths()).containsExactly("/getaa?s=2&u=two");
    }

    @Test
    void aFavouriteWithNoArtIsNoArt() {
        String key = rig.favourite("Radio One", null);

        assertThat(problem(rig.art.favourite(key, ArtRig.ANY)).extensions()).containsEntry("reason", "no-art");
    }

    @Test
    void aFavouritesMatchingTagIsNotModified() {
        String key = rig.favourite("Radio One", ART);
        String id = rig.states.catalogue().favourites().get(0).art();

        assertThat(rig.art.favourite(key, new ArtRequest("\"" + id + "\"", mediaType -> true)))
            .isEqualTo(new ArtOutcome.NotModified(id));
    }

    @Test
    void anAbsoluteUrlIsAskedOfThePlayerWhoseAddressItNames() {
        rig = new ArtRig(ArtRig.limits(), Topologies.of(1, Map.of(1, 1401, 2, 1402), 1, 2));
        rig.plays(1, "http://127.0.0.1:1402/getaa?s=9");
        rig.sonos.art().of(2, ArtRig.PNG);

        assertThat(rig.room(1)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.sonos.art().fetches(2)).isEqualTo(1);
        assertThat(rig.sonos.art().fetches(1)).isZero();
        assertThat(rig.sonos.art().paths()).containsExactly("/getaa?s=9");
    }

    @Test
    void anAbsoluteUrlThatNamesNoPlayerIsNoArtAndAsksNobody() {
        rig = new ArtRig(ArtRig.limits(), Topologies.of(1, Map.of(1, 1401, 2, 1402), 1, 2));
        rig.plays(1, "http://127.0.0.1:1403/getaa?s=9");

        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");
        assertThat(rig.sonos.art().fetches(1) + rig.sonos.art().fetches(2)).isZero();
    }

    @Test
    void anAbsoluteUrlThatNamesNoPlayerIsNotCachedSoAPlayerThatAppearsIsAsked() {
        rig = new ArtRig(ArtRig.limits(), Topologies.of(1, Map.of(1, 1401, 2, 1402), 1, 2));
        rig.plays(1, "http://127.0.0.1:1403/getaa?s=9");
        rig.sonos.art().of(3, ArtRig.PNG);
        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");

        rig.sonos.publish(Topologies.of(2, Map.of(1, 1401, 2, 1402, 3, 1403), 1, 2, 3));

        assertThat(rig.room(1)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.sonos.art().fetches(3)).isEqualTo(1);
    }

    @Test
    void anAsleepRoomHasNoArtThroughTheService() {
        rig.plays(1, ART);
        Topology visible = Topologies.of(2, 2, 3, 4, 5);
        rig.sonos.publish(new Topology(visible.players(), visible.groups(), List.of(),
            List.of(new VanishedDevice(FakeIds.player(1), VanishedDevice.SLEEPING_REASON)), 2));

        ArtOutcome outcome = rig.room(1);

        assertThat(problem(outcome).extensions()).containsEntry("reason", "no-art");
        assertThat(rig.sonos.art().fetches(1)).isZero();
    }

    @Test
    void anAbsoluteUrlWithoutAPortNamesNoPlayer() {
        rig = new ArtRig(ArtRig.limits(), Topologies.of(1, Map.of(1, 1401, 2, 1402), 1, 2));
        rig.plays(1, "http://127.0.0.1/getaa?s=9");

        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");
        assertThat(rig.sonos.art().fetches(1) + rig.sonos.art().fetches(2)).isZero();
    }

    @Test
    void anAbsoluteUrlToAnOfflinePlayerIsOffline() {
        rig = new ArtRig(ArtRig.limits(), Topologies.of(1, Map.of(1, 1401, 2, 1402), 1, 2));
        rig.plays(1, "http://127.0.0.1:1402/getaa?s=9");
        rig.sonos.statusOf(2, false, false);

        assertProblem(rig.room(1), ProblemType.DEVICE_OFFLINE);
    }

    private static int lowestHashed(int... players) {
        int lowest = players[0];
        for (int player : players) {
            if (FakeIds.player(player).hashed()
                .compareTo(FakeIds.player(lowest).hashed()) < 0) {
                lowest = player;
            }
        }
        return lowest;
    }

    private static int[] excluding(int player) {
        return IntStream.rangeClosed(1, 5).filter(number -> number != player).toArray();
    }
}
