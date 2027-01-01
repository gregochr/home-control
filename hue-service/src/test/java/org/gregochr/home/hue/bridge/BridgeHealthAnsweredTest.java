package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Whether the bridge has answered for its identity and for the app key, told once and only after the value it gave
 * rise to, so no flag is ever said before it is so.
 */
class BridgeHealthAnsweredTest {

    private final List<String> log = new ArrayList<>();
    private final BridgeHealth health = new BridgeHealth(new BridgeStatusListener() {
        @Override
        public void online(boolean online) {
            log.add("online:" + online);
        }

        @Override
        public void attempted() {
            log.add("attempted");
        }

        @Override
        public void tlsAnswered() {
            log.add("tlsAnswered");
        }

        @Override
        public void keyAnswered() {
            log.add("keyAnswered");
        }

        @Override
        public void tlsFailed(boolean failed) {
            log.add("tlsFailed:" + failed);
        }

        @Override
        public void keyRejected(boolean rejected) {
            log.add("keyRejected:" + rejected);
        }

        @Override
        public void cacheChanged(CacheView view) {
            log.add("cache");
        }
    });

    private static BridgeResult<JsonNode> refused(int status) {
        return new BridgeErrors<>(status, List.of());
    }

    @Test
    void aSuccessAnswersBothOnce() {
        health.record(new Ok<JsonNode>(null));
        health.record(new Ok<JsonNode>(null));

        assertThat(log).containsExactly("tlsAnswered", "keyAnswered");
    }

    @Test
    void aRefusedKeyIsToldBeforeItIsAnswered() {
        health.record(refused(403));

        assertThat(log).containsExactly("tlsAnswered", "keyRejected:true", "keyAnswered");
    }

    @Test
    void anotherStatusShowsTheIdentityOnly() {
        health.record(refused(404));

        assertThat(log).containsExactly("tlsAnswered");
    }

    @Test
    void aCertificateThatDoesNotVerifyIsToldBeforeItIsAnswered() {
        health.record(new Unreachable<JsonNode>(Reason.TLS));

        assertThat(log).containsExactly("tlsFailed:true", "tlsAnswered");
    }

    @Test
    void anotherBridgeThanTheConfiguredOneAnswersTheIdentity() {
        health.identityMismatch();

        assertThat(log).containsExactly("tlsFailed:true", "tlsAnswered");
    }

    @Test
    void aBridgeThatCannotBeReachedAnswersNothing() {
        health.record(new Unreachable<JsonNode>(Reason.CONNECT_REFUSED));
        health.attemptEnded();

        assertThat(log).containsExactly("attempted");
    }

    @Test
    void aCatchUpAnswersBothBeforeItSaysOnline() {
        BridgeKit.caughtUp(health);

        assertThat(log).containsExactly("cache", "tlsAnswered", "keyAnswered", "online:true", "attempted");
    }
}
