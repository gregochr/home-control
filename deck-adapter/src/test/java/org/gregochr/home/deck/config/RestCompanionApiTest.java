package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.deck.companion.PushResult;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The contract of the Companion call (Companion is not ours, so there is no pact): the exact request the adapter
 * makes, and what each answer becomes. {@code MockRestServiceServer} stands in for Companion, so nothing touches a
 * network.
 */
@Tag("spring")
class RestCompanionApiTest {

    private static final String BASE = "http://127.0.0.1:8000";

    private final MockRestServiceServer companion;
    private final RestCompanionApi api;
    private final Deadline deadline = Deadline.after(new ManualTicker(), Duration.ofSeconds(2));

    RestCompanionApiTest() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        companion = MockRestServiceServer.bindTo(builder).build();
        api = new RestCompanionApi(builder.build());
    }

    @Test
    void aValueIsPostedAsAJsonStringToTheVariablesPath() {
        companion.expect(requestTo(BASE + "/api/custom-variable/hue_room_lounge_on/value"))
            .andExpect(method(HttpMethod.POST)).andExpect(header("Content-Type", "application/json"))
            .andExpect(headerDoesNotExist("Origin")).andExpect(headerDoesNotExist("Authorization"))
            .andExpect(content().bytes("\"1\"".getBytes(StandardCharsets.UTF_8))).andRespond(withSuccess());

        PushResult result = api.set("hue_room_lounge_on", "1", deadline);

        assertThat(result).isEqualTo(new PushResult.Ok(200));
        companion.verify();
    }

    @Test
    void anEmptyValueIsTheJsonEmptyString() {
        companion.expect(requestTo(BASE + "/api/custom-variable/deck_last_error/value"))
            .andExpect(header("Content-Type", "application/json"))
            .andExpect(content().bytes("\"\"".getBytes(StandardCharsets.UTF_8))).andRespond(withSuccess());

        assertThat(api.set("deck_last_error", "", deadline)).isEqualTo(new PushResult.Ok(200));
        companion.verify();
    }

    @Test
    void aNumericLookingValueIsStillAJsonString() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value"))
            .andExpect(content().bytes("\"42\"".getBytes(StandardCharsets.UTF_8))).andRespond(withSuccess());

        assertThat(api.set("a", "42", deadline)).isEqualTo(new PushResult.Ok(200));
        companion.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "  padded  ", "\ttab\n", "say \"hi\"", "back\\slash", "line1\nline2\r\n",
        "Sigur Rós – Hoppípolla", "snow \u2603 and \uD83C\uDFB5", "{\"a\":1}", "true", "null", "12"})
    void theBodyIsAValidJsonStringThatDecodesToTheExactValue(String value) {
        AtomicReference<byte[]> body = new AtomicReference<>();
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value")).andExpect(header("Content-Type",
            "application/json")).andRespond(request -> {
                body.set(((MockClientHttpRequest) request).getBodyAsBytes());
                return withSuccess().createResponse(request);
            });

        assertThat(api.set("a", value, deadline)).isEqualTo(new PushResult.Ok(200));

        JsonNode node = JsonMapper.builder().build().readTree(body.get());
        assertThat(node.isString()).isTrue();
        assertThat(node.stringValue()).isEqualTo(value);
    }

    @Test
    void aTwoHundredAndFourIsTaken() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value"))
            .andRespond(withStatus(HttpStatus.NO_CONTENT));

        assertThat(api.set("a", "1", deadline)).isEqualTo(new PushResult.Ok(204));
    }

    @Test
    void aFourOhFourIsMissingAndRaisesNoException() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value"))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(api.set("a", "1", deadline)).isEqualTo(new PushResult.Missing());
    }

    @Test
    void aFourHundredIsRejectedAndRaisesNoException() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value"))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThat(api.set("a", "1", deadline)).isEqualTo(new PushResult.Rejected(400));
    }

    @Test
    void aFiveHundredMeansCompanionIsDownAndRaisesNoException() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(api.set("a", "1", deadline)).isEqualTo(new PushResult.Down("status-500"));
    }

    @Test
    void aFailureOfTheExchangeIsDownWithOneWordAndNeverTheUrlOrTheValue() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value")).andRespond(request -> {
            throw new DeadlineFailure("reset");
        });

        PushResult result = api.set("a", "secret value", deadline);

        assertThat(result).isEqualTo(new PushResult.Down("reset"));
        assertThat(result.describe()).doesNotContain("127.0.0.1").doesNotContain("secret");
    }

    @Test
    void aTimeoutIsDownAsATimeout() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value")).andRespond(request -> {
            throw new HttpTimeoutException("took too long");
        });

        assertThat(api.set("a", "1", deadline)).isEqualTo(new PushResult.Down("timeout"));
    }

    @Test
    void anyOtherIoFailureIsDownAsIo() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value")).andRespond(request -> {
            throw new IOException("broken pipe to 127.0.0.1");
        });

        PushResult result = api.set("a", "1", deadline);

        assertThat(result).isEqualTo(new PushResult.Down("io"));
        assertThat(result.describe()).doesNotContain("127.0.0.1");
    }

    @Test
    void anInterruptedExchangeIsInterruptedAndNotCompanionBeingDown() {
        companion.expect(requestTo(BASE + "/api/custom-variable/a/value")).andRespond(request -> {
            throw new InterruptedIOException("the exchange was interrupted");
        });

        assertThat(api.set("a", "1", deadline)).isEqualTo(new PushResult.Interrupted());
    }
}
