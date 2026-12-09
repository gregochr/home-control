package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.junit.jupiter.api.Test;

class BridgeTransportTest {

    @Test
    void aLimitThatHasAlreadyPassedTimesOutWithoutSendingAnything() throws Exception {
        try (ClientRig rig = ClientRig.start();
                BridgeHttpClients clients = BridgeHttpClients.create(rig.trust(null), Duration.ofSeconds(2))) {
            BridgeTransport transport = new BridgeTransport(clients.command(),
                new BridgeEndpoint(rig.fake.base(), new AppKey(ClientRig.APP_KEY)), rig.clock, 1_000);
            BridgeRequest request = new BridgeRequest("GET", "/clip/v2/resource", null, CallClass.GROUP);

            assertThat(transport.send(request, rig.deadlineIn(Duration.ZERO), true))
                .isEqualTo(new TimedOut<>(Stage.REQUEST, true));
            assertThat(transport.send(request, rig.deadlineIn(Duration.ofSeconds(-1)), false))
                .isEqualTo(new TimedOut<>(Stage.REQUEST, false));
            assertThat(rig.fake.requests()).isEmpty();
        }
    }

    @Test
    void aResetAfterTheResponseBeganIsADeviceErrorSoItIsNeverRetried() {
        assertThat(BridgeTransport.afterFailure(new Unreachable<>(Reason.RESET), true))
            .isEqualTo(new BridgeErrors<>(0, List.of("The connection closed after the bridge began to answer")));
    }

    @Test
    void aResetBeforeTheResponseBeganIsLeftForTheRetry() {
        assertThat(BridgeTransport.afterFailure(new Unreachable<>(Reason.RESET), false))
            .isEqualTo(new Unreachable<>(Reason.RESET));
    }

    @Test
    void anyOtherFailureAfterTheResponseBeganIsLeftAsItIs() {
        assertThat(BridgeTransport.afterFailure(new Unreachable<>(Reason.NO_ROUTE), true))
            .isEqualTo(new Unreachable<>(Reason.NO_ROUTE));
        assertThat(BridgeTransport.afterFailure(new BridgeErrors<>(0, List.of("x")), true))
            .isEqualTo(new BridgeErrors<>(0, List.of("x")));
    }
}
