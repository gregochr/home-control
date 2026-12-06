package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** At most 8 event streams per remote address and 32 in all; a refused client gets 503 problem JSON. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
class SubscriberLimitTest {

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

    private static MockHttpServletRequestBuilder stream(String address) {
        return get("/v1/events").accept(MediaType.TEXT_EVENT_STREAM).with(request -> {
            request.setRemoteAddr(address);
            return request;
        });
    }

    @Test
    void aNinthStreamFromOneAddressIsRefused() throws Exception {
        for (int i = 0; i < 8; i++) {
            mvc.perform(stream("10.1.1.1")).andExpect(request().asyncStarted());
        }
        assertThat(slots.held("10.1.1.1")).isEqualTo(8);
        mvc.perform(stream("10.1.1.1")).andExpect(status().isServiceUnavailable())
            .andExpect(header().string("Retry-After", "5"))
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:subscriber-limit"));
        mvc.perform(stream("10.1.1.2")).andExpect(request().asyncStarted());
    }

    @Test
    void aThirtyThirdStreamInAllIsRefused() throws Exception {
        for (int i = 1; i <= 32; i++) {
            mvc.perform(stream("10.2." + i + ".1")).andExpect(request().asyncStarted());
        }
        assertThat(sessions.count()).isEqualTo(32);
        mvc.perform(stream("10.2.99.1")).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:subscriber-limit"));
        assertThat(slots.held("10.2.99.1")).isZero();
        assertThat(sessions.count()).isEqualTo(32);
    }
}
