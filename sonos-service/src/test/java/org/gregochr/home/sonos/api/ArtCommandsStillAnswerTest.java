package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.art.ArtService;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.Images;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Art fetches are slow and bounded, and must never stop a command from being accepted. */
class ArtCommandsStillAnswerTest extends SonosApiTestBase {

    private static final int PLAYERS = 4;
    private static final long READ_SEQ = 1_000_000;

    @Autowired
    private ArtService art;

    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void letGo() {
        sonos.art().unhold();
        pool.shutdownNow();
    }

    @Test
    void aCommandRunsToItsOutcomeWhileEverySlotIsHeldAndFollowersAreParked() throws Exception {
        sonos.publish(Topologies.of(READ_SEQ, 1, 2, 3, 4));
        for (int player = 1; player <= PLAYERS; player++) {
            int number = player;
            TrackState track = new TrackState.Present(new Track("T", "A", "B"), new ArtRef("/getaa?s=held" + number));
            sonos.report(number, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:" + number,
                SourceKind.RADIO, null, null, null, track, 25, false, false));
            sonos.art().of(number, new ArtResult.Image(ImageType.PNG, Images.png(300, 300)));
        }
        Gate gate = sonos.art().hold();
        List<Future<MockHttpServletResponse>> held = new ArrayList<>();
        for (int player = 1; player <= PLAYERS; player++) {
            String path = "/v1/rooms/room_" + player + "/art";
            held.add(pool.submit(() -> mvc.perform(get(path)).andReturn().getResponse()));
        }
        Eventually.await("four fetches hold the four slots", () -> arrivals() == PLAYERS);
        List<Future<MockHttpServletResponse>> followers = new ArrayList<>();
        for (int count = 0; count < 3; count++) {
            followers.add(pool.submit(() -> mvc.perform(get("/v1/rooms/room_1/art")).andReturn().getResponse()));
        }

        Eventually.await("three followers are parked on the held fetch", () -> art.followers() == 3);

        MockHttpServletResponse command = performAndWait(post("/v1/rooms/room_1/pause"));

        assertThat(command.getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(command.getContentAsString(), "$.status")).isEqualTo("succeeded");
        assertThat(sonos.calls()).contains("pause(1)");
        assertThat(art.followers()).as("the art is still held while the command has finished").isEqualTo(3);
        gate.release();
        for (Future<MockHttpServletResponse> response : held) {
            assertThat(response.get(TestPatience.SECONDS, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
        }
        for (Future<MockHttpServletResponse> response : followers) {
            assertThat(response.get(TestPatience.SECONDS, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
        }
    }

    /** Performs the request and, if the answer is deferred (Prefer: wait), the async dispatch that completes it. */
    private MockHttpServletResponse performAndWait(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult result = mvc.perform(builder.header("Prefer", "wait=10")).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    private int arrivals() {
        int total = 0;
        for (int player = 1; player <= PLAYERS; player++) {
            total += sonos.art().fetches(player);
        }
        return total;
    }
}
