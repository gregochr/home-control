package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.junit.jupiter.api.Test;

class BridgeTransportTest {

    @Test
    void aLimitThatHasAlreadyPassedTimesOutWithoutSendingAnything() throws Exception {
        try (ClientRig rig = ClientRig.start();
                BridgeHttpClients clients = BridgeHttpClients.create(rig.trust(null), Duration.ofSeconds(2))) {
            BridgeTransport transport = new BridgeTransport(clients.command(),
                new BridgeEndpoint(rig.fake.base(), new AppKey(ClientRig.APP_KEY)), rig.clock, 1_000);
            BridgeRequest request = new BridgeRequest("GET", "/clip/v2/resource", null, CallClass.GROUP);

            assertThat(transport.send(request, rig.clock.instant(), true))
                .isEqualTo(new TimedOut<>(Stage.REQUEST, true));
            assertThat(transport.send(request, rig.clock.instant().minusSeconds(1), false))
                .isEqualTo(new TimedOut<>(Stage.REQUEST, false));
            assertThat(rig.fake.requests()).isEmpty();
        }
    }
}
