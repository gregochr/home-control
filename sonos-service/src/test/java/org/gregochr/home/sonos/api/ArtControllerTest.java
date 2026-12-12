package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Images;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The two art endpoints over HTTP: their headers, their statuses, and that no error ever depends on Accept. */
class ArtControllerTest extends SonosApiTestBase {

    private static final AtomicInteger COUNTER = new AtomicInteger();
    private static final ArtResult.Image PNG = new ArtResult.Image(ImageType.PNG,
        Images.png(300, 300));

    private String art;

    @Autowired
    private RoomStates states;

    @BeforeEach
    void aFreshArtForEveryTest() {
        art = "/getaa?s=" + COUNTER.incrementAndGet() + "&u=lounge";
    }

    private void roomPlays(String art) {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, null, null,
            null, new TrackState.Present(new Track("Title", "Artist", "Album"), art == null ? null : new ArtRef(art)),
            25, false, false));
    }

    private String favourite(String art) {
        List<Favourite> listed = List.of(new Favourite("FV:1", "Radio One", FavouriteType.INSTANT_PLAY, "x-test:fv",
            "<DIDL/>", "object.item", null, art));
        sonos.favouritesAre(new CallResult.Ok<>(listed));
        states.favouritesLoaded(listed);
        return states.catalogue().favourites().get(0).key().value();
    }

    private String roomId() {
        return states.roomArt(ResourceKey.of("room_1")).orElseThrow().id();
    }

    private static ResultMatcher securityHeaders() {
        return result -> {
            header().string("Cross-Origin-Resource-Policy", "same-origin").match(result);
            header().string("X-Content-Type-Options", "nosniff").match(result);
            header().string("Content-Security-Policy", "default-src 'none'; sandbox").match(result);
        };
    }

    private ResultActions problemUnder(MockHttpServletRequestBuilder request, int status, String slug)
        throws Exception {
        return mvc.perform(request.header("Accept", "image/jpeg")).andExpect(status().is(status))
            .andExpect(problem(slug)).andExpect(securityHeaders());
    }

    @Test
    void aRoomsArtIsTheImageWithItsSniffedTypeItsTagAndEveryProtectiveHeader() throws Exception {
        roomPlays(art);
        sonos.art().of(1, PNG);

        byte[] body = mvc.perform(get("/v1/rooms/room_1/art")).andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "image/png"))
            .andExpect(header().string("ETag", "\"" + roomId() + "\""))
            .andExpect(header().string("Cache-Control", "no-cache"))
            .andExpect(header().longValue("Content-Length", PNG.size())).andExpect(securityHeaders())
            .andReturn().getResponse().getContentAsByteArray();

        assertThat(body).isEqualTo(PNG.bytes());
    }

    @Test
    void aFavouritesArtIsCachedPrivatelyForFiveMinutes() throws Exception {
        String key = favourite(art);
        sonos.art().of(sonosLowest(), PNG);

        mvc.perform(get("/v1/favourites/" + key + "/art")).andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "image/png"))
            .andExpect(header().string("Cache-Control", "private, max-age=300"))
            .andExpect(header().exists("ETag")).andExpect(securityHeaders());
    }

    @Test
    void aMatchingIfNoneMatchIs304WithTheTagTheSameHeadersAndNoFetch() throws Exception {
        roomPlays(art);
        String id = roomId();

        mvc.perform(get("/v1/rooms/room_1/art").header("If-None-Match", "\"" + id + "\""))
            .andExpect(status().isNotModified()).andExpect(header().string("ETag", "\"" + id + "\""))
            .andExpect(header().string("Cache-Control", "no-cache")).andExpect(securityHeaders());

        assertThat(sonos.art().fetches(1)).isZero();
    }

    @Test
    void theTagStopsAnswering304OnceTheSpeakerClearsItsMetadataAndTheArtIsGone() throws Exception {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, "<DIDL/>",
            null, null, TrackState.CLEARED, 25, false, false, new ArtRef(art), null));
        String id = roomId();
        mvc.perform(get("/v1/rooms/room_1/art").header("If-None-Match", "\"" + id + "\""))
            .andExpect(status().isNotModified());

        sonos.report(1, new PlayerReport(null, null, null, "", null, null, TrackState.ABSENT, null, null, null, null,
            null));

        assertThat(states.roomArt(ResourceKey.of("room_1")).orElseThrow().id()).isNull();
        mvc.perform(get("/v1/rooms/room_1/art").header("If-None-Match", "\"" + id + "\""))
            .andExpect(status().isNotFound()).andExpect(problem("not-found")).andExpect(securityHeaders());
    }

    @Test
    void aFavourites304KeepsItsCacheControl() throws Exception {
        String key = favourite(art);
        String id = states.catalogue().favourites().get(0).art();

        mvc.perform(get("/v1/favourites/" + key + "/art").header("If-None-Match", "\"" + id + "\""))
            .andExpect(status().isNotModified()).andExpect(header().string("Cache-Control", "private, max-age=300"))
            .andExpect(securityHeaders());
    }

    @Test
    void headAnswersAsGetWouldWithTheSameHeaders() throws Exception {
        roomPlays(art);
        sonos.art().of(1, PNG);

        mvc.perform(head("/v1/rooms/room_1/art")).andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "image/png"))
            .andExpect(header().string("ETag", "\"" + roomId() + "\""))
            .andExpect(header().string("Cache-Control", "no-cache"))
            .andExpect(header().longValue("Content-Length", PNG.size())).andExpect(securityHeaders());
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/png", "image/*", "*/*", "image/png, image/jpeg", "image/jpeg;q=0.5, image/png",
        "image/*;q=0, image/png", "*/*;q=0, image/png", "image/png;q=0.1, */*;q=0", "image/png, image/png;q=0"})
    void anAcceptThatAdmitsThePngIsServed(String accept) throws Exception {
        roomPlays(art);
        sonos.art().of(1, PNG);

        mvc.perform(get("/v1/rooms/room_1/art").header("Accept", accept)).andExpect(status().isOk());
    }

    @Test
    void anImageTheAcceptRefusesIs406AsProblemJsonAndTheImageStaysCached() throws Exception {
        roomPlays(art);
        sonos.art().of(1, PNG);

        problemUnder(get("/v1/rooms/room_1/art"), 406, "not-acceptable");
        mvc.perform(get("/v1/rooms/room_1/art").header("Accept", "image/png")).andExpect(status().isOk());

        assertThat(sonos.art().fetches(1)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"*/*, image/png;q=0", "image/*;q=0.5, image/png;q=0", "image/png;q=0, */*;q=1",
        "image/*, image/png;q=0, image/jpeg", "*/*;q=0.8, image/*;q=0"})
    void theMostSpecificRangeDecidesSoAZeroQualityOnThePngExcludesItEvenUnderAWildcard(String accept)
        throws Exception {
        roomPlays(art);
        sonos.art().of(1, PNG);

        mvc.perform(get("/v1/rooms/room_1/art").header("Accept", accept)).andExpect(status().isNotAcceptable())
            .andExpect(problem("not-acceptable")).andExpect(securityHeaders());
    }

    @Test
    void ifNoneMatchStarIs304WhenThereIsArtAndTheSpeakerIsNotAsked() throws Exception {
        roomPlays(art);

        mvc.perform(get("/v1/rooms/room_1/art").header("If-None-Match", "*")).andExpect(status().isNotModified())
            .andExpect(header().string("ETag", "\"" + roomId() + "\"")).andExpect(securityHeaders());

        assertThat(sonos.art().fetches(1)).isZero();
    }

    @Test
    void ifNoneMatchStarIsNotA304WhenThereIsNoArt() throws Exception {
        roomPlays(null);

        mvc.perform(get("/v1/rooms/room_1/art").header("If-None-Match", "*")).andExpect(status().isNotFound())
            .andExpect(problem("not-found")).andExpect(securityHeaders());
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json", "text/html", "image/jpeg;q=0", "not a media type", "image/svg+xml"})
    void anAcceptThatAdmitsNoSupportedImageIs406BeforeAnyFetch(String accept) throws Exception {
        roomPlays(art);
        sonos.art().of(1, PNG);

        mvc.perform(get("/v1/rooms/room_1/art").header("Accept", accept)).andExpect(status().isNotAcceptable())
            .andExpect(problem("not-acceptable")).andExpect(securityHeaders());

        assertThat(sonos.art().fetches(1)).isZero();
    }

    @Test
    void anUnknownRoomOrFavouriteIs404UnderAnImageAcceptWithTheHeaders() throws Exception {
        problemUnder(get("/v1/rooms/nowhere/art"), 404, "unknown-resource");
        problemUnder(get("/v1/favourites/nowhere/art"), 404, "unknown-resource");
    }

    @Test
    void noArtIs404NotFoundWithTheNoArtReasonUnderAnImageAccept() throws Exception {
        roomPlays(null);

        problemUnder(get("/v1/rooms/room_1/art"), 404, "not-found").andExpect(jsonPath("$.reason").value("no-art"));
    }

    @Test
    void anOfflineSpeakerIs503WithRetryAfterUnderAnImageAccept() throws Exception {
        roomPlays(art);
        sonos.statusOf(1, false, false);

        problemUnder(get("/v1/rooms/room_1/art"), 503, "device-offline").andExpect(header().string("Retry-After", "5"));
    }

    @Test
    void aSpeakerErrorIs502UnderAnImageAccept() throws Exception {
        roomPlays(art);
        sonos.art().of(1, new ArtResult.SpeakerError());

        problemUnder(get("/v1/rooms/room_1/art"), 502, "device-error");
    }

    @Test
    void aTimeoutIs504UnderAnImageAccept() throws Exception {
        roomPlays(art);
        sonos.art().of(1, new ArtResult.TimedOut());

        problemUnder(get("/v1/rooms/room_1/art"), 504, "device-timeout");
    }

    @Test
    void anOriginIs403AsProblemJson() throws Exception {
        mvc.perform(get("/v1/rooms/room_1/art").header("Origin", "https:" + "//evil.example")
                .header("Accept", "image/png"))
            .andExpect(status().isForbidden()).andExpect(problem("forbidden-origin")).andExpect(securityHeaders());
        mvc.perform(get("/v1/favourites/lounge_radio/art").header("Origin", "https:" + "//evil.example"))
            .andExpect(status().isForbidden()).andExpect(securityHeaders());
    }

    @Test
    void aWrongMethodOnAnArtPathIs405WithTheHeaders() throws Exception {
        mvc.perform(post("/v1/rooms/room_1/art")).andExpect(status().isMethodNotAllowed())
            .andExpect(securityHeaders());
        mvc.perform(delete("/v1/favourites/lounge_radio/art")).andExpect(status().isMethodNotAllowed())
            .andExpect(securityHeaders());
    }

    @Test
    void anArtPathWithAnotherDepthIsNotAnArtPathAndGetsNoArtHeaders() throws Exception {
        mvc.perform(get("/v1/rooms/room_1/art/extra")).andExpect(header().doesNotExist("Content-Security-Policy"));
    }

    @Test
    void theRoomsStateAndTheCatalogueCarryTheArtIdAndNeverTheReference() throws Exception {
        roomPlays(art);
        String key = favourite(art);
        String id = roomId();

        String room = mvc.perform(get("/v1/rooms/room_1")).andExpect(status().isOk())
            .andExpect(jsonPath("$.reported.art").value(id)).andReturn().getResponse().getContentAsString();
        String catalogue = mvc.perform(get("/v1/catalogue")).andExpect(status().isOk())
            .andExpect(jsonPath("$.favourites[0].key").value(key))
            .andExpect(jsonPath("$.favourites[0].art").value(states.catalogue().favourites().get(0).art()))
            .andReturn().getResponse().getContentAsString();

        assertThat(room).doesNotContain("getaa").doesNotContain("lounge\"");
        assertThat(catalogue).doesNotContain("getaa");
    }

    @Test
    void theStateStreamNeverCarriesTheReference() throws Exception {
        roomPlays(art);

        String state = mvc.perform(get("/v1/state")).andExpect(status().isOk()).andReturn().getResponse()
            .getContentAsString();

        assertThat(state).contains(roomId()).doesNotContain("getaa");
    }

    private int sonosLowest() {
        int lowest = 1;
        if (FakeIds.player(2).hashed()
            .compareTo(FakeIds.player(1).hashed()) < 0) {
            lowest = 2;
        }
        return lowest;
    }
}
