package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.lifecycle.ServiceLifecycle;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

/** Once the service has stopped, a new event stream is refused: shutdown has closed the ones there were. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventsAfterStopTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ServiceLifecycle lifecycle;

    @Autowired
    private SubscriberSlots slots;

    @Autowired
    private SseSessions sessions;

    @Test
    void aStreamOpenedAfterStopIs503ShuttingDownAndHoldsNoSlot() throws Exception {
        lifecycle.stop();

        mvc.perform(get("/v1/events").accept(MediaType.TEXT_EVENT_STREAM).header("X-Client-Id", "test_client"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(header().string("Retry-After", "5"))
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:shutting-down"));

        assertThat(slots.held("127.0.0.1")).isZero();
        assertThat(sessions.count()).isZero();
        assertThat(sessions.closing()).isTrue();
    }
}
