package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * An event stream needs an {@code X-Client-Id}: the custom header makes a browser preflight, and the preflight's
 * {@code Origin} is refused, so a web page cannot hold subscriber slots with a plain no-cors GET.
 */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
class EventsClientIdTest {

    private static final String PROBLEM = "urn:home-control:problem:invalid-request";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SubscriberSlots slots;

    @Autowired
    private SseSessions sessions;

    @AfterEach
    void closeStreams() {
        sessions.closeAll(Duration.ofSeconds(2));
    }

    @Test
    void aStreamWithoutAClientIdIsRefusedBeforeAnySlotIsTaken() throws Exception {
        mvc.perform(get("/v1/events").accept(MediaType.TEXT_EVENT_STREAM)).andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value(PROBLEM));
        assertThat(slots.held("127.0.0.1")).isZero();
        assertThat(sessions.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "Bad Label!", "UPPER"})
    void aBlankOrMalformedClientIdIsRefusedBeforeAnySlotIsTaken(String value) throws Exception {
        mvc.perform(get("/v1/events").header("X-Client-Id", value)).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.type").value(PROBLEM))
            .andExpect(jsonPath("$.detail").value("An event stream needs an X-Client-Id header naming the client, "
                + "such as deck"));
        assertThat(slots.held("127.0.0.1")).isZero();
        assertThat(sessions.count()).isZero();
    }

    @Test
    void aValidClientIdOpensTheStream() throws Exception {
        mvc.perform(get("/v1/events").header("X-Client-Id", "deck_adapter")).andExpect(request().asyncStarted());
        assertThat(slots.held("127.0.0.1")).isEqualTo(1);
    }

    @Test
    void aBrowserPreflightForTheStreamIsRefusedAsAForbiddenOrigin() throws Exception {
        mvc.perform(options("/v1/events").header("Origin", "https://evil.example")
            .header("Access-Control-Request-Method", "GET").header("Access-Control-Request-Headers", "x-client-id"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:forbidden-origin"));
        assertThat(sessions.count()).isZero();
    }

    @Test
    void theClientIdStaysOptionalOnOtherEndpoints() throws Exception {
        mvc.perform(get("/v1/state")).andExpect(status().isOk());
    }
}
