package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.List;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MvcResult;

/** The item endpoint on the running service (docs/STEP-12.md section 3). */
class SonosItemApiTest extends SonosApiTestBase {

    private static final String ID = "pl.00000000000000000000000000000000";
    private static final String ITEM = "{\"item\":{\"provider\":\"apple-music\",\"type\":\"playlist\",\"id\":\""
        + ID + "\"},\"title\":\"Made Up Dinner\"}";

    @Test
    void anItemIs202AndIsPlayedOnTheCoordinator() throws Exception {
        mvc.perform(json(post("/v1/rooms/room_2/item"), ITEM)).andExpect(status().isAccepted());

        Eventually.await("the play", () -> sonos.calls().contains("playItem(1,playlist)"));
    }

    @Test
    void aLinkIsTurnedIntoItsItem() throws Exception {
        mvc.perform(json(post("/v1/rooms/room_1/item"),
            "{\"link\":\"https:" + "//music.apple.com/gb/album/a/111?i=222\",\"volume\":10}"))
            .andExpect(status().isAccepted());

        Eventually.await("the play", () -> sonos.calls().contains("playItem(1,track)"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"item\":{\"provider\":\"spotify\",\"type\":\"album\",\"id\":\"1\"}}|unknown-provider",
        "{\"item\":{\"provider\":\"global-player\",\"type\":\"album\",\"id\":\"1\"}}|unknown-type",
        "{\"item\":{\"provider\":\"apple-music\",\"type\":\"mix\",\"id\":\"1\"}}|unknown-type",
        "{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"secret%22id\"}}|invalid-id",
        "{\"link\":\"https://secret.example.com/gb/album/a/1\"}|unsupported-link"})
    void aBadBodyIs400WithItsReasonAndNothingOfItAndNothingIsSent(String body, String reason) throws Exception {
        List<String> before = sonos.calls();

        String answer = mvc.perform(json(post("/v1/rooms/room_1/item"), body)).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request")).andExpect(jsonPath("$.reason").value(reason))
            .andReturn().getResponse().getContentAsString();

        assertThat(answer).doesNotContain("secret").doesNotContain("spotify");
        assertThat(sonos.commandsSince(before)).isEmpty();
    }

    @Test
    void theStateServedNamesTheItemARoomIsLoadedWith() throws Exception {
        sonos.report(1, new PlayerReport(null, "x-rincon-queue:RINCON_00000000000101400#0", SourceKind.QUEUE, null,
            null, null, TrackState.ABSENT, null, null, null, null, "song%3a4321?sid=204&sn=1"));

        Eventually.await("the item", () -> served("/v1/rooms/room_1").contains("\"item\":{"));
        assertThat(JsonPath.<Map<String, String>>read(served("/v1/rooms/room_1"), "$.reported.item"))
            .isEqualTo(Map.of("provider", "apple-music", "type", "track", "id", "4321"));
    }

    @Test
    void theStateServedNamesTheStationARoomIsLoadedWith() throws Exception {
        sonos.report(1, new PlayerReport(null, "x-sonosapi-stream:global_svc_374?sid=279&flags=40&sn=3",
            SourceKind.RADIO, null, null, null, TrackState.ABSENT, null, null, null));

        Eventually.await("the item", () -> served("/v1/rooms/room_1").contains("\"item\":{"));
        assertThat(JsonPath.<Map<String, String>>read(served("/v1/rooms/room_1"), "$.reported.item"))
            .isEqualTo(Map.of("provider", "global-player", "type", "station", "id", "global_svc_374"));
    }

    private String served(String path) {
        try {
            return mvc.perform(get(path)).andReturn().getResponse().getContentAsString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void neitherItemNorLinkIs400AndAnUnknownRoomIs404() throws Exception {
        mvc.perform(post("/v1/rooms/room_1/item")).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request"));
        mvc.perform(json(post("/v1/rooms/nowhere/item"), ITEM)).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @Test
    void anOfflineRoomIs503() throws Exception {
        sonos.statusOf(1, false, false);

        mvc.perform(json(post("/v1/rooms/room_1/item"), ITEM)).andExpect(status().isServiceUnavailable())
            .andExpect(problem("device-offline"));
    }

    @Test
    void withoutMembersAnOfflineCoordinatorIs503AndWithThemItIsNot() throws Exception {
        sonos.statusOf(1, false, false);

        mvc.perform(json(post("/v1/rooms/room_2/item"), ITEM)).andExpect(status().isServiceUnavailable())
            .andExpect(problem("device-offline"));
        mvc.perform(json(post("/v1/rooms/room_2/item"), ITEM.replaceFirst("\\{", "{\"members\":[],")))
            .andExpect(status().isAccepted());
    }

    @Test
    void aRefusedPlaysProblemNamesTheItemAndNeitherTitleNorStateShowsAnything() throws Exception {
        sonos.failNext(Step.PLAY, 1, new CallResult.Refused<Void>(Refusal.UNPLAYABLE, 714, Step.ADD_TO_QUEUE));

        MvcResult waiting = mvc.perform(json(post("/v1/rooms/room_1/item"), ITEM).header("Prefer", "wait=10"))
            .andReturn();
        if (waiting.getRequest().isAsyncStarted()) {
            waiting = mvc.perform(asyncDispatch(waiting)).andReturn();
        }
        assertThat(waiting.getResponse().getStatus()).isEqualTo(409);
        String outcome = waiting.getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(outcome, "$.reason")).isEqualTo("unplayable");
        assertThat(JsonPath.<String>read(outcome, "$.failedStep")).isEqualTo("add-to-queue");
        assertThat(JsonPath.<String>read(outcome, "$.item")).isEqualTo("apple-music:playlist:" + ID);

        assertThat(outcome).doesNotContain("Made Up Dinner");
        assertThat(mvc.perform(get("/v1/state")).andReturn().getResponse().getContentAsString())
            .doesNotContain("Made Up Dinner").doesNotContain(ID);
    }
}
