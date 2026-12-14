package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;

class DiscoveryRoundsTest {

    @Test
    void aRoundThreadThatIsRunningIsSeenAndOnceItHasEndedIsNot() throws Exception {
        for (String name : new String[] {"sonos-mdns-round", "sonos-ssdp-round"}) {
            CountDownLatch release = new CountDownLatch(1);
            Thread round = Thread.ofVirtual().name(name).start(() -> {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            assertThat(DiscoveryRounds.running()).as(name + " while it runs").isTrue();

            release.countDown();
            round.join();
            DiscoveryRounds.awaitNone();
            assertThat(DiscoveryRounds.running()).as(name + " after it ended").isFalse();
        }
    }
}
