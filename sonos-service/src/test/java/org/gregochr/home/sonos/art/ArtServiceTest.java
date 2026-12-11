package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.stream.IntStream;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The art service end to end over the real assembler: its order of checks and its answers. */
class ArtServiceTest {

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
    void anUnknownRoomIs404BeforeAnythingElseIsLooked() {
        ArtOutcome outcome = rig.art.room("nowhere", new ArtRequest("\"x\"", mediaType -> false));

        assertProblem(outcome, ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.sonos.art().fetches(1)).isZero();
    }

    @Test
    void aMalformedRoomKeyIsUnknownNotAnError() {
        assertProblem(rig.art.room("Not A Key!", ArtRig.ANY), ProblemType.UNKNOWN_RESOURCE);
    }

    @Test
    void anUnknownFavouriteIs404() {
        assertProblem(rig.art.favourite("nowhere", ArtRig.ANY), ProblemType.UNKNOWN_RESOURCE);
        assertProblem(rig.art.favourite("Not A Key!", ArtRig.ANY), ProblemType.UNKNOWN_RESOURCE);
    }

    @Test
    void anAcceptThatAdmitsNoImageIs406BeforeAnyFetch() {
        rig.plays(1, ART);

        assertProblem(rig.art.room("room_1", new ArtRequest(null, mediaType -> false)), ProblemType.NOT_ACCEPTABLE);
        assertThat(rig.sonos.art().fetches(1)).isZero();
    }

    @Test
    void anAcceptThatAdmitsOnlyPngIsEnoughToTryAndOnlyJpegToo() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);

        assertThat(rig.art.room("room_1", new ArtRequest(null, "image/png"::equals)))
            .isInstanceOf(ArtOutcome.Served.class);
        assertProblem(rig.art.room("room_1", new ArtRequest(null, "image/jpeg"::equals)), ProblemType.NOT_ACCEPTABLE);
    }

    @Test
    void aRoomWithNoArtIs404WithTheNoArtReason() {
        rig.plays(1, null);

        Problem problem = problem(rig.room(1));

        assertThat(problem.type()).isEqualTo(ProblemType.NOT_FOUND);
        assertThat(problem.extensions()).containsEntry("reason", "no-art");
        assertThat(rig.sonos.art().fetches(1)).isZero();
    }

    @Test
    void aReferenceThatBreaksTheShapeRulesIsNoArtAndNothingIsFetched() {
        rig.plays(1, "/getaa?x/../y");

        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");
        assertThat(rig.sonos.art().fetches(1)).isZero();
    }

    @Test
    void theImageIsServedWithTheRoomsArtIdAsItsTag() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);

        ArtOutcome outcome = rig.room(1);

        assertThat(outcome).isEqualTo(new ArtOutcome.Served(ArtRig.PNG.type(), ArtRig.PNG.bytes(), rig.idOf(1)));
        assertThat(rig.sonos.art().paths()).containsExactly(ART);
    }

    @Test
    void aMatchingIfNoneMatchIsNotModifiedWithoutAFetch() {
        rig.plays(1, ART);
        String id = rig.idOf(1);

        ArtOutcome outcome = rig.art.room("room_1", new ArtRequest("\"" + id + "\"", mediaType -> true));

        assertThat(outcome).isEqualTo(new ArtOutcome.NotModified(id));
        assertThat(rig.sonos.art().fetches(1)).isZero();
    }

    @Test
    void aWeakTagAndAListOfTagsMatchToo() {
        rig.plays(1, ART);
        String id = rig.idOf(1);

        assertThat(rig.art.room("room_1", new ArtRequest("W/\"" + id + "\"", mediaType -> true)))
            .isInstanceOf(ArtOutcome.NotModified.class);
        assertThat(rig.art.room("room_1", new ArtRequest("\"other\", \"" + id + "\"", mediaType -> true)))
            .isInstanceOf(ArtOutcome.NotModified.class);
    }

    @Test
    void aTagThatIsNotTheIdIsNotAMatchAndStarIsNotSupported() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);

        assertThat(rig.art.room("room_1", new ArtRequest("\"other\"", mediaType -> true)))
            .isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.art.room("room_1", new ArtRequest("*", mediaType -> true)))
            .isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.art.room("room_1", new ArtRequest("", mediaType -> true)))
            .isInstanceOf(ArtOutcome.Served.class);
    }

    @Test
    void aMatchingTagIsNotModifiedEvenWhenTheSpeakerIsOffline() {
        rig.plays(1, ART);
        String id = rig.idOf(1);
        rig.sonos.statusOf(1, false, false);

        assertThat(rig.art.room("room_1", new ArtRequest("\"" + id + "\"", mediaType -> true)))
            .isEqualTo(new ArtOutcome.NotModified(id));
    }

    @Test
    void anOfflineSpeakerIs503DeviceOfflineAndNothingIsFetched() {
        rig.plays(1, ART);
        rig.sonos.statusOf(1, false, false);

        assertProblem(rig.room(1), ProblemType.DEVICE_OFFLINE);
        assertThat(rig.sonos.art().fetches(1)).isZero();
    }

    @Test
    void theSecondRequestIsServedFromTheCacheWithoutAFetch() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);

        rig.room(1);
        ArtOutcome second = rig.room(1);

        assertThat(second).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(1);
    }

    @Test
    void theCachedImageStillServesAfterTheSpeakerGoesOffline() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);
        rig.room(1);
        rig.sonos.statusOf(1, false, false);

        assertProblem(rig.room(1), ProblemType.DEVICE_OFFLINE);
    }

    @Test
    void whenTheArtChangesTheNewArtIsFetched() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);
        rig.room(1);

        rig.plays(1, "/getaa?s=2&u=other");
        rig.room(1);

        assertThat(rig.sonos.art().paths()).containsExactly(ART, "/getaa?s=2&u=other");
    }

    @Test
    void aNoArtFromTheSpeakerIsKeptSixtySecondsAndThenAskedAgain() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, new ArtResult.NotFound());

        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");
        rig.room(1);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(1);

        rig.ticker.advance(Duration.ofSeconds(60));
        rig.room(1);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(2);
    }

    @Test
    void aRefusedFetchIsNoArt() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, new ArtResult.Refused(ArtRefusal.REDIRECT));

        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");
    }

    @Test
    void aSpeakerErrorIs502DeviceErrorAndIsNeverCached() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, new ArtResult.SpeakerError());

        assertProblem(rig.room(1), ProblemType.DEVICE_ERROR);
        assertProblem(rig.room(1), ProblemType.DEVICE_ERROR);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(2);
    }

    @Test
    void aTimeoutIs504DeviceTimeoutKeptTenSecondsForThatKeyOnly() {
        rig.plays(1, ART);
        rig.plays(2, "/getaa?s=2");
        rig.sonos.art().of(1, new ArtResult.TimedOut());
        rig.sonos.art().of(2, ArtRig.PNG);

        assertProblem(rig.room(1), ProblemType.DEVICE_TIMEOUT);
        assertProblem(rig.room(1), ProblemType.DEVICE_TIMEOUT);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(1);
        assertThat(rig.room(2)).isInstanceOf(ArtOutcome.Served.class);

        rig.ticker.advance(Duration.ofSeconds(10));
        rig.room(1);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(2);
    }

    @Test
    void aSniffedTypeTheAcceptRefusesIs406AndTheImageStaysCached() {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);

        assertProblem(rig.art.room("room_1", new ArtRequest(null, "image/jpeg"::equals)), ProblemType.NOT_ACCEPTABLE);
        assertThat(rig.art.room("room_1", new ArtRequest(null, "image/png"::equals)))
            .isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(1);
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
    void aSourceThatHasGoneOnceIsResolvedAgainAndTheSecondAskSucceeds() {
        rig.plays(1, ART);
        rig.sonos.art().sequence(1, new ArtResult.SourceGone(), ArtRig.PNG);

        assertThat(rig.room(1)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(2);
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
