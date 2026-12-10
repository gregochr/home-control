package org.gregochr.home.thermostat.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.thermostat.device.ThermostatMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ValidationTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    @Test
    void aSetpointWithoutARampJumps() {
        assertThat(Validation.setpoint(json("{\"setpointC\":21.5}"))).isEqualTo(new SetpointSpec(21.5, null));
    }

    @Test
    void aSetpointWithARampTakesSeconds() {
        assertThat(Validation.setpoint(json("{\"setpointC\":21,\"rampSeconds\":600}")))
            .isEqualTo(new SetpointSpec(21.0, Duration.ofSeconds(600)));
        assertThat(Validation.setpoint(json("{\"setpointC\":21,\"rampSeconds\":null}")).ramp()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"setpointC\":4.9}", "{\"setpointC\":30.1}", "{\"setpointC\":\"warm\"}",
        "{\"setpointC\":21,\"rampSeconds\":0}", "{\"setpointC\":21,\"rampSeconds\":86401}",
        "{\"setpointC\":21,\"rampSeconds\":1.5}", "{\"setpointC\":21,\"rampSeconds\":\"x\"}"})
    void aBadSetpointBodyIsRejected(String body) {
        assertThatThrownBy(() -> Validation.setpoint(json(body))).isInstanceOf(CommandRejectedException.class)
            .extracting(e -> ((CommandRejectedException) e).problem().status()).isEqualTo(400);
    }

    @Test
    void aMissingSetpointBodyIsRejected() {
        assertThatThrownBy(() -> Validation.setpoint(null)).isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void theBoundsOfASetpointAreAllowed() {
        assertThat(Validation.setpoint(json("{\"setpointC\":5}")).setpointC()).isEqualTo(5.0);
        assertThat(Validation.setpoint(json("{\"setpointC\":30}")).setpointC()).isEqualTo(30.0);
        assertThat(Validation.setpoint(json("{\"setpointC\":21,\"rampSeconds\":1}")).ramp())
            .isEqualTo(Duration.ofSeconds(1));
        assertThat(Validation.setpoint(json("{\"setpointC\":21,\"rampSeconds\":86400}")).ramp())
            .isEqualTo(Duration.ofDays(1));
    }

    @Test
    void aModeIsReadInAnyCase() {
        assertThat(Validation.mode(json("{\"mode\":\"Off\"}"))).isEqualTo(new ModeSpec(ThermostatMode.OFF));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"mode\":\"cool\"}", "{\"mode\":3}"})
    void aBadModeBodyIsRejected(String body) {
        assertThatThrownBy(() -> Validation.mode(json(body))).isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void aMissingModeBodyIsRejected() {
        assertThatThrownBy(() -> Validation.mode(null)).isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void aBoostWithNoBodyIsTwentyTwoDegreesForThirtyMinutes() {
        assertThat(Validation.boost(null)).isEqualTo(new BoostSpec(22.0, Duration.ofMinutes(30)));
        assertThat(Validation.boost(json("{}"))).isEqualTo(new BoostSpec(22.0, Duration.ofMinutes(30)));
        assertThat(Validation.boost(json("{\"minutes\":null}")).length()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void aBoostTakesItsOwnSetpointAndMinutes() {
        assertThat(Validation.boost(json("{\"setpointC\":24,\"minutes\":90}")))
            .isEqualTo(new BoostSpec(24.0, Duration.ofMinutes(90)));
        assertThat(Validation.boost(json("{\"minutes\":180}")).length()).isEqualTo(Duration.ofMinutes(180));
        assertThat(Validation.boost(json("{\"minutes\":1}")).length()).isEqualTo(Duration.ofMinutes(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"minutes\":0}", "{\"minutes\":181}", "{\"minutes\":2.5}", "{\"minutes\":\"x\"}",
        "{\"setpointC\":40}"})
    void aBadBoostBodyIsRejected(String body) {
        assertThatThrownBy(() -> Validation.boost(json(body))).isInstanceOf(CommandRejectedException.class);
    }
}
