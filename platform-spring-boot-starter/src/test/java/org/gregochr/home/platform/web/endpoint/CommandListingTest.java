package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** {@code GET /v1/commands}: newest first, filtered by resource and client, with a capped limit. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class CommandListingTest {

    @Autowired
    private MockMvc mvc;

    private String enqueue(String lamp, String client) throws Exception {
        String body = mvc.perform(post("/v1/lamps/" + lamp + "/on").header("X-Client-Id", client))
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.commandId");
    }

    /** The listing is fed as the workers record outcomes, so wait until it holds the expected number. */
    private String listing(int expected, MockHttpServletRequestBuilder request) {
        String[] body = new String[1];
        await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(TestPatience.NETWORK)
            .untilAsserted(() -> {
                body[0] = mvc.perform(request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.commands.length()").value(expected)).andReturn().getResponse()
                    .getContentAsString();
            });
        return body[0];
    }

    @Test
    void commandsAreListedNewestFirstWithTheirResourceAndClient() throws Exception {
        String first = enqueue("desk", "listing_a");
        // Newest means newest recorded, and separate resources have separate workers: let the first finish first.
        listing(1, get("/v1/commands").param("client", "listing_a"));
        String second = enqueue("hall", "listing_a");
        String third = enqueue("desk", "listing_b");
        String body = listing(2, get("/v1/commands").param("client", "listing_a"));
        List<String> ids = JsonPath.read(body, "$.commands[*].commandId");
        assertThat(ids).containsExactly(second, first);
        assertThat(JsonPath.<List<String>>read(body, "$.commands[*].resource")).containsExactly("lamps/hall",
            "lamps/desk");
        assertThat(JsonPath.<List<String>>read(body, "$.commands[*].clientId")).containsOnly("listing_a");
        String narrowed = listing(1, get("/v1/commands").param("resource", "lamps/desk").param("client", "listing_b"));
        assertThat(JsonPath.<String>read(narrowed, "$.commands[0].commandId")).isEqualTo(third);
    }

    @Test
    void theResourceFilterNarrowsToOneResource() throws Exception {
        enqueue("desk", "listing_c");
        enqueue("hall", "listing_c");
        String body = listing(1, get("/v1/commands").param("resource", "lamps/hall").param("client", "listing_c"));
        assertThat(JsonPath.<String>read(body, "$.commands[0].resource")).isEqualTo("lamps/hall");
    }

    @Test
    void theLimitDefaultsToFiftyAndIsCappedAtTwoHundred() throws Exception {
        for (int i = 0; i < 60; i++) {
            enqueue("desk", "listing_d");
        }
        listing(60, get("/v1/commands").param("client", "listing_d").param("limit", "100000"));
        listing(50, get("/v1/commands").param("client", "listing_d"));
        listing(7, get("/v1/commands").param("client", "listing_d").param("limit", "7"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "-200"})
    void aLimitUnderOneIsInvalid(String limit) throws Exception {
        mvc.perform(get("/v1/commands").param("limit", limit)).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:invalid-request"));
    }

    @Test
    void aLimitThatIsNotANumberIsInvalid() throws Exception {
        mvc.perform(get("/v1/commands").param("limit", "many")).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:invalid-request"));
    }

    @Test
    void aClientWithNoCommandsGetsAnEmptyList() throws Exception {
        mvc.perform(get("/v1/commands").param("client", "nobody")).andExpect(status().isOk())
            .andExpect(jsonPath("$.commands").isEmpty());
    }
}
