package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.regex.Matcher;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.SseFraming;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The service's own stream, opened through its real filters and controller, is framed the way the deck-adapter reads
 * it (STEP-5, 5c): an event stream whose first frame has an {@code id:} line the deck's pattern accepts, which is the
 * epoch and the sequence number of the envelope in its {@code data:}. Pact cannot check a stream, and the deck's
 * {@code StreamCompatibilityTest} reads a stand-in application, so this is the check against the service itself. The
 * pattern is {@link SseFraming#EVENT_ID}, the one definition the deck-adapter's own test ties to its reader.
 */
@Tag("spring")
class EventStreamFramingTest extends SonosApiTestBase {

    @Autowired
    private SseSessions sessions;

    private static String text(MockHttpServletResponse response) {
        return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    void theFirstFrameIsASnapshotWhoseIdIsTheEpochAndTheSequenceNumber() throws Exception {
        MvcResult opened = mvc.perform(get("/v1/events").header("Accept", "text/event-stream")
            .header("X-Client-Id", "deck_adapter")).andExpect(request().asyncStarted()).andReturn();
        MockHttpServletResponse response = opened.getResponse();
        try {
            Eventually.await("the first frame", () -> text(response)
                .contains("\n\n"));

            SseFraming.Frame frame = SseFraming.firstFrame(text(response));

            assertThat(response.getContentType()).startsWith("text/event-stream");
            assertThat(frame.id()).matches(SseFraming.EVENT_ID);
            assertThat(JsonPath.<String>read(frame.data(), "$.type")).isEqualTo("snapshot");
            assertThat(frame.id()).isEqualTo(JsonPath.<String>read(frame.data(), "$.epoch") + "-"
                + JsonPath.<Integer>read(frame.data(), "$.seq"));
            // Behind it the heartbeat, its line as it always was, then the service's time
            Eventually.await("the heartbeat", () -> SseFraming.HEARTBEAT.matcher(text(response)).find());
            Matcher heartbeat = SseFraming.HEARTBEAT.matcher(text(response));
            assertThat(heartbeat.find()).isTrue();
            assertThat(Instant.parse(heartbeat.group(1)))
                .isAfterOrEqualTo(Instant.parse(JsonPath.<String>read(frame.data(), "$.ts")));
        } finally {
            sessions.closeAll(Duration.ofSeconds(5));
        }
    }
}
