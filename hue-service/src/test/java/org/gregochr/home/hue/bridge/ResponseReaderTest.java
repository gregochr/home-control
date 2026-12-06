package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ResponseReaderTest {

    private final ResponseReader reader = new ResponseReader(BridgeJson.mapper());

    private BridgeResult<JsonNode> read(int status, String body) {
        return reader.read(status, body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void a200WithNoErrorsIsOkWithTheWholeBody() {
        BridgeResult<JsonNode> result = read(200, "{\"errors\":[],\"data\":[{\"rid\":\"x\"}]}");

        assertThat(result).isInstanceOf(Ok.class);
        assertThat(((Ok<JsonNode>) result).body().path("data").get(0).path("rid").stringValue()).isEqualTo("x");
    }

    @Test
    void a200WithErrorsIsBridgeErrorsNotSuccess() {
        assertThat(read(200, "{\"errors\":[{\"description\":\"device is unreachable\"}],\"data\":[]}"))
            .isEqualTo(new BridgeErrors<>(200, List.of("device is unreachable")));
    }

    @Test
    void a207WithErrorsIsBridgeErrorsWithEveryDescription() {
        assertThat(read(207, "{\"errors\":[{\"description\":\"one\"},{\"description\":\"two\"}]}"))
            .isEqualTo(new BridgeErrors<>(207, List.of("one", "two")));
    }

    @Test
    void anErrorWithNoDescriptionStillCounts() {
        assertThat(read(200, "{\"errors\":[{}]}")).isEqualTo(new BridgeErrors<>(200, List.of("")));
    }

    @Test
    void a4xxWithErrorsKeepsTheStatusAndDescriptions() {
        assertThat(read(404, "{\"errors\":[{\"description\":\"resource not found\"}]}"))
            .isEqualTo(new BridgeErrors<>(404, List.of("resource not found")));
        assertThat(read(400, "{\"errors\":[{\"description\":\"invalid body\"}]}"))
            .isEqualTo(new BridgeErrors<>(400, List.of("invalid body")));
    }

    @Test
    void a4xxOr5xxWithNoBodyIsBridgeErrorsWithNoDescriptions() {
        assertThat(read(404, "")).isEqualTo(new BridgeErrors<>(404, List.of()));
        assertThat(read(500, "")).isEqualTo(new BridgeErrors<>(500, List.of()));
        assertThat(read(401, "")).isEqualTo(new BridgeErrors<>(401, List.of()));
    }

    @Test
    void a4xxWithABodyThatIsNotJsonIsStillBridgeErrors() {
        assertThat(read(502, "<html>bad gateway</html>")).isEqualTo(new BridgeErrors<>(502, List.of()));
    }

    @Test
    void aStatusJustOutsideTheSuccessRangeIsBridgeErrors() {
        assertThat(read(199, "{}")).isEqualTo(new BridgeErrors<>(199, List.of()));
        assertThat(read(300, "{}")).isEqualTo(new BridgeErrors<>(300, List.of()));
        assertThat(read(299, "{}")).isInstanceOf(Ok.class);
        assertThat(read(200, "{}")).isInstanceOf(Ok.class);
    }

    @Test
    void a200ThatIsNotJsonOrNotAnObjectIsAnError() {
        assertThat(read(200, "not json"))
            .isEqualTo(new BridgeErrors<>(200, List.of("The response was not valid JSON")));
        assertThat(read(200, "")).isEqualTo(new BridgeErrors<>(200, List.of("The response was not valid JSON")));
        assertThat(read(200, "[1,2]"))
            .isEqualTo(new BridgeErrors<>(200, List.of("The response was not valid JSON")));
    }

    @Test
    void a503IsTheBridgeBootingEvenWithErrorsInTheBody() {
        assertThat(read(503, "")).isEqualTo(new Unreachable<>(Reason.BOOTING));
        assertThat(read(503, "{\"errors\":[{\"description\":\"x\"}]}")).isEqualTo(new Unreachable<>(Reason.BOOTING));
    }

    @Test
    void a429IsRateLimited() {
        assertThat(read(429, "")).isEqualTo(new RateLimited<>());
        assertThat(read(429, "{\"errors\":[{\"description\":\"x\"}]}")).isEqualTo(new RateLimited<>());
    }
}
