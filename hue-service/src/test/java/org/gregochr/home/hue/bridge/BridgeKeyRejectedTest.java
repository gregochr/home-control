package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * A revoked or invalid app key (HTTP 401 or 403 on any call): told to the listener and logged once per change of
 * state, and never repeated while it lasts.
 */
class BridgeKeyRejectedTest {

    private final RecordingListener listener = new RecordingListener();
    private final BridgeHealth health = new BridgeHealth(listener);

    private static BridgeResult<JsonNode> refused(int status) {
        return new BridgeErrors<>(status, List.of("unauthorized user"));
    }

    private static BridgeResult<JsonNode> ok() {
        return new Ok<>(null);
    }

    static List<ILoggingEvent> errors(LogCapture log) {
        return log.events().stream().filter(event -> event.getLevel() == Level.ERROR).toList();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aRefusedKeyIsToldToTheListenerAndLoggedOnceAtErrorWithAPointerToSetup(int status) {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(refused(status));

            assertThat(listener.log()).containsExactly("key:true");
            assertThat(errors(log)).hasSize(1);
            assertThat(errors(log).get(0).getFormattedMessage()).contains("HTTP " + status).contains("app key")
                .contains("docs/SETUP.md").contains("Making a new key, or revoking the old one");
        }
    }

    @Test
    void aKeyThatStaysRefusedIsNotToldOrLoggedAgain() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(refused(401));
            health.record(refused(401));
            health.record(refused(403));

            assertThat(listener.log()).containsExactly("key:true");
            assertThat(errors(log)).hasSize(1);
        }
    }

    @Test
    void anAnswerThatIsNotARefusalClearsItAndANewRefusalIsLoggedAgain() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(refused(403));
            health.record(ok());
            health.record(ok());
            health.record(refused(401));

            assertThat(listener.log()).containsExactly("key:true", "key:false", "key:true");
            assertThat(errors(log)).hasSize(2);
        }
    }

    @Test
    void aRefusalThatAlternatesWithARateLimitIsLoggedOnceAndNeverFlips() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(refused(401));
            health.record(new RateLimited<>());
            health.record(refused(401));

            assertThat(listener.log()).containsExactly("key:true");
            assertThat(errors(log)).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 500, 502, 503})
    void anotherHttpErrorIsNeutralSoItDoesNotClearARefusedKey(int status) {
        health.record(refused(403));

        health.record(new BridgeErrors<>(status, List.of()));
        health.record(refused(403));

        assertThat(listener.log()).containsExactly("key:true");
    }

    @Test
    void onlyASuccessClearsARefusedKeyAfterNeutralAnswers() {
        health.record(refused(401));
        health.record(new RateLimited<>());
        health.record(new BridgeErrors<>(500, List.of()));
        health.record(new Unreachable<>(Reason.BOOTING));
        health.record(ok());

        assertThat(listener.log()).containsExactly("key:true", "key:false");
    }

    @Test
    void anErrorWithNoStatusSaysNothingAboutTheKey() {
        health.record(refused(401));

        health.record(new BridgeErrors<>(0, List.of("The response was not valid JSON")));

        assertThat(listener.log()).containsExactly("key:true");
    }

    @Test
    void aFailureToReachTheBridgeSaysNothingAboutTheKey() {
        health.record(refused(401));

        health.record(new Unreachable<>(Reason.RESET));
        health.record(new Unreachable<>(Reason.BOOTING));

        assertThat(listener.log()).containsExactly("key:true");
    }

    @Test
    void aCatchUpProvesTheKeyAndClearsIt() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            health.record(refused(403));

            BridgeKit.caughtUp(health);

            assertThat(listener.log()).containsExactly("key:true", "key:false", "online:true");
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.INFO)
                .anySatisfy(event -> assertThat(event.getFormattedMessage()).contains("accepts the app key again"));
            assertThat(errors(log)).hasSize(1);
        }
    }

    @Test
    void aCatchUpWithTheKeyAlreadyGoodSaysNothingAboutIt() {
        BridgeKit.caughtUp(health);

        assertThat(listener.log()).containsExactly("online:true");
    }
}
