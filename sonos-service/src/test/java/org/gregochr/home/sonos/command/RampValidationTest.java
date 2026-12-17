package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.testing.Bodies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The rules for a ramp request's body (STEP-9 2.1). */
class RampValidationTest {

    private static final String OK = """
        {"rampKey":"sleep-1","curve":"cubic","from":40,"to":0,"durationMs":60000,"thenOff":true}""";

    private final ManualClock clock = new ManualClock();
    private final RampWindow window = new RampWindow(clock, Duration.ofHours(1), Duration.ofHours(4));

    private RampRequest ramp(String body) {
        return RampValidation.ramp(Bodies.json(body), window);
    }

    private void refused(String body) {
        assertThatThrownBy(() -> ramp(body)).isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void aWholeRequestIsRead() {
        RampRequest request = ramp(OK);

        assertThat(request).isEqualTo(new RampRequest("sleep-1", Curve.CUBIC, 40, 0, 60_000, null, true,
            clock.instant()));
    }

    @Test
    void everythingButTheKeyTheCurveTheTargetAndTheDurationIsOptional() {
        RampRequest request = ramp("""
            {"rampKey":"k","curve":"wake","to":30,"durationMs":1000}""");

        assertThat(request).isEqualTo(new RampRequest("k", Curve.WAKE, null, 30, 1_000, null, false, clock.instant()));
    }

    @Test
    void aRequestWithNoStartAtRecordsWhenItWasAcceptedAsItsStart() {
        RampRequest request = ramp("""
            {"rampKey":"k","curve":"wake","to":30,"durationMs":1000}""");

        assertThat(request.startAt()).isNull();
        assertThat(request.acceptedAt()).isEqualTo(clock.instant());
        assertThat(request.requestedStart()).isEqualTo(clock.instant());
    }

    @Test
    void aStartAtIsTheRequestedStartWhateverTheAcceptanceTime() {
        Instant ahead = clock.instant().plusSeconds(60);
        RampRequest request = ramp("{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000,"
            + "\"startAt\":\"" + ahead + "\"}");

        assertThat(request.requestedStart()).isEqualTo(ahead);
    }

    @Test
    void aRequestMadeWithoutAClockHasNoRequestedStart() {
        assertThat(new RampRequest("k", Curve.LINEAR, null, 3, 5_000, null, false).requestedStart()).isNull();
    }

    @Test
    void fieldsThisServiceDoesNotUseAreIgnoredSoOneBodyCanGoToEitherService() {
        RampRequest request = ramp("""
            {"rampKey":"k","curve":"linear","to":30,"durationMs":5000,"mirekFrom":300,"mirekTo":400,"x":1}""");

        assertThat(request.to()).isEqualTo(30);
    }

    @Test
    void theFingerprintIsTheSameForTheSameRampInAnyFieldOrder() {
        RampRequest first = ramp("""
            {"rampKey":"k","curve":"linear","from":50,"to":30,"durationMs":5000}""");
        RampRequest second = ramp("""
            {"durationMs":5000,"to":30,"from":50,"curve":"linear","rampKey":"k","mirekTo":1,"mirekFrom":2}""");
        RampRequest other = ramp("""
            {"rampKey":"k","curve":"linear","from":50,"to":31,"durationMs":5000}""");

        assertThat(first.fingerprint()).isEqualTo(second.fingerprint()).isNotEqualTo(other.fingerprint());
    }

    @Test
    void aStartInTheFutureOrTheRecentPastIsKeptAndAPastOneNeedsFrom() {
        Instant ahead = clock.instant().plusSeconds(600);
        Instant behind = clock.instant().minusSeconds(600);

        assertThat(ramp("{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000,\"startAt\":\"" + ahead
            + "\"}").startAt()).isEqualTo(ahead);
        assertThat(ramp("{\"rampKey\":\"k\",\"curve\":\"linear\",\"from\":9,\"to\":3,\"durationMs\":5000,"
            + "\"startAt\":\"" + behind + "\"}").startAt()).isEqualTo(behind);
        refused("{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000,\"startAt\":\"" + behind
            + "\"}");
    }

    @Test
    void aStartTooFarAheadOrBehindIsRefused() {
        refused("{\"rampKey\":\"k\",\"curve\":\"linear\",\"from\":9,\"to\":3,\"durationMs\":5000,\"startAt\":\""
            + clock.instant().plus(Duration.ofHours(1)).plusSeconds(1) + "\"}");
        refused("{\"rampKey\":\"k\",\"curve\":\"linear\",\"from\":9,\"to\":3,\"durationMs\":5000,\"startAt\":\""
            + clock.instant().minus(Duration.ofHours(4)).minusSeconds(1) + "\"}");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "[]",
        "{}",
        "{\"curve\":\"linear\",\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"has space\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":1,\"curve\":\"linear\",\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"CUBIC\",\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"steep\",\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":101,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":-1,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3.5,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":\"3\",\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"from\":101,\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"from\":\"x\",\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"from\":3,\"to\":3,\"durationMs\":5000}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":999}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":14400001}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":\"5000\"}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000,\"thenOff\":\"yes\"}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000,\"startAt\":\"tomorrow\"}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000,\"startAt\":5}",
        "{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000,\"startAt\":\"2026-12-05T10:00:00\"}"})
    void aBodyThatBreaksARuleIsRefused(String body) {
        assertThatThrownBy(() -> RampValidation.ramp(body.isEmpty() ? null : Bodies.json(body), window))
            .isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void theLongestKeyAndTheLimitsOfTheTargetAreAccepted() {
        String key = "a".repeat(64);

        assertThat(ramp("{\"rampKey\":\"" + key + "\",\"curve\":\"linear\",\"from\":100,\"to\":0,"
            + "\"durationMs\":14400000}").rampKey()).isEqualTo(key);
        refused("{\"rampKey\":\"" + key + "a\",\"curve\":\"linear\",\"to\":3,\"durationMs\":5000}");
    }
}
