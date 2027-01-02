package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.junit.jupiter.api.Test;

/**
 * A rejected bridge certificate or identity (H6a, D15): logged at ERROR once per episode, like the refused app key,
 * and at INFO when it clears. The lines carry no certificate, bridge id or address.
 */
class BridgeTlsLogTest {

    private final RecordingListener listener = new RecordingListener();
    private final BridgeHealth health = new BridgeHealth(listener);

    private static List<ILoggingEvent> at(LogCapture log, Level level) {
        return log.events().stream().filter(event -> event.getLevel() == level).toList();
    }

    @Test
    void aTlsRejectionIsLoggedOnceAtErrorHoweverManyRequestsRepeatIt() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(new Unreachable<>(Reason.TLS));
            health.record(new Unreachable<>(Reason.TLS));
            health.record(new Unreachable<>(Reason.TLS));

            assertThat(at(log, Level.ERROR)).hasSize(1);
            assertThat(at(log, Level.ERROR).get(0).getFormattedMessage())
                .isEqualTo("The Hue bridge's TLS check failed: its certificate or identity is not the expected one. "
                    + "The bridge is treated as offline until the check passes again.");
            assertThat(at(log, Level.ERROR).get(0).getArgumentArray()).isNull();
            assertThat(at(log, Level.INFO)).isEmpty();
        }
    }

    @Test
    void anIdentityMismatchIsTheSameEpisodeAsATlsRejection() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(new Unreachable<>(Reason.TLS));
            health.identityMismatch();

            assertThat(at(log, Level.ERROR)).hasSize(1);
        }
    }

    @Test
    void anIdentityMismatchAloneIsLoggedAtError() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.identityMismatch();

            assertThat(at(log, Level.ERROR)).hasSize(1);
        }
    }

    @Test
    void aCatchUpClearsItWithOneInfoLine() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(new Unreachable<>(Reason.TLS));

            BridgeKit.caughtUp(health);
            BridgeKit.caughtUp(health);

            assertThat(at(log, Level.INFO)).extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("The Hue bridge's TLS check passes again");
            assertThat(at(log, Level.ERROR)).hasSize(1);
        }
    }

    @Test
    void aSuccessfulCallClearsATlsRejectionButNotAnIdentityMismatch() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(new Unreachable<>(Reason.TLS));
            health.identityMismatch();

            health.record(new Ok<>(null));

            assertThat(at(log, Level.INFO)).as("the mismatch still holds").isEmpty();
        }
    }

    @Test
    void aSuccessfulCallEndsAnEpisodeAndALaterRejectionStartsANewOne() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(new Unreachable<>(Reason.TLS));
            health.record(new Ok<>(null));
            health.record(new Unreachable<>(Reason.TLS));

            assertThat(at(log, Level.ERROR)).hasSize(2);
            assertThat(at(log, Level.INFO)).extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("The Hue bridge's TLS check passes again");
        }
    }

    @Test
    void otherUnreachableReasonsLogNoTlsLine() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(new Unreachable<>(Reason.CONNECT_REFUSED));
            health.record(new Unreachable<>(Reason.NO_ROUTE));

            assertThat(at(log, Level.ERROR)).isEmpty();
        }
    }

    @Test
    void aMismatchThenARejectionThenACatchUpIsOneErrorAndOneInfo() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.identityMismatch();
            health.record(new Unreachable<>(Reason.TLS));
            BridgeKit.caughtUp(health);

            assertThat(at(log, Level.ERROR)).hasSize(1);
            assertThat(at(log, Level.INFO)).hasSize(1);
        }
    }
}
