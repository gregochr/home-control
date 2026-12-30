package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A reconnect forced while a session is beginning. */
class StreamSessionStartTest {

    private MonitorRig m;

    @AfterEach
    void stop() {
        m.close();
    }

    @Test
    void aReconnectForcedAsASessionBeginsDoesNotRefuseThatSessionsOwnRead() throws Exception {
        m = MonitorRig.create(1_000);
        m.rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply());
        m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, MonitorRig.snapshot()));
        StreamControl control = new StreamControl(m.rig.clock.ticker(), m.loopWaiter);
        m.health.onForcedReconnect(control::force);
        StreamSession session = new StreamSession(m.client, m.cache, m.health, control, new MonitorEnvironment(
            m.rig.clock.ticker(), m.loopWaiter, new FixedRandom(0.5), m.scheduler, m.liveness),
            MonitorRig.stream(1_000));
        control.beforeNextTake(m.health::forceReconnect);

        CompletableFuture<StreamSession.End> ended = CompletableFuture.supplyAsync(() -> {
            try {
                return session.run();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        m.listener.awaitCount("online:true", 1);
        control.stop();

        assertThat(ended.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isEqualTo(StreamSession.End.STOPPED);
    }
}
