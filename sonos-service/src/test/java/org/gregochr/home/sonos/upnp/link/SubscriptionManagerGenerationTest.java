package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PLAYER;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A renewal's answer that comes back after the entry was replaced by a newer generation, which is itself renewing, is
 * stale: it must not be applied to the replacement, and the SID it granted is unsubscribed.
 */
class SubscriptionManagerGenerationTest {

    private static final String SID_OLD = "uuid:FAKE-SID-1";
    private static final String SID_OLD_RENEWED = "uuid:FAKE-SID-2";
    private static final String SID_NEW = "uuid:FAKE-SID-3";
    private static final String SID_NEW_RENEWED = "uuid:FAKE-SID-4";
    private static final LinkKey TOPOLOGY = new LinkKey(PLAYER, EventService.ZONE_GROUP_TOPOLOGY);
    private static final String PATH = GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY);

    private SubHarness h;
    private CountDownLatch oldGate;
    private CountDownLatch newGate;

    @BeforeEach
    void start() {
        h = new SubHarness(TestTimings.normal(), true);
        oldGate = h.speaker.gate();
        newGate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.unsubscribe(PATH), new Answer(200, "", Map.of()));
    }

    @AfterEach
    void stop() {
        oldGate.countDown();
        newGate.countDown();
        h.close();
    }

    private long subscribes() {
        return h.seen("SUBSCRIBE").size();
    }

    @Test
    void aRenewalAnswerOfAReplacedGenerationIsNotAppliedToItsReplacementAndItsSidIsUnsubscribed() {
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_OLD, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(oldGate, granted(SID_OLD_RENEWED, 1800)));
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_NEW, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(newGate, granted(SID_NEW_RENEWED, 1800)));
        h.manager.sync(Map.of(TOPOLOGY, new SubscriptionManager.Want(h.address(), 1)), Set.of(TOPOLOGY));
        Eventually.await("the first grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(TOPOLOGY, 1);
        Eventually.await("the first renewal to reach the speaker", () -> subscribes() == 2);
        // The player rebooted: the entry is replaced by a new generation, which is subscribed and then renewing.
        h.manager.sync(Map.of(TOPOLOGY, new SubscriptionManager.Want(h.address(), 2)), Set.of(TOPOLOGY));
        Eventually.await("the replacement's grant", () -> subscribes() == 3 && h.manager.activeCount() == 1);
        h.manager.renew(TOPOLOGY, 2);
        Eventually.await("the replacement's renewal to reach the speaker", () -> subscribes() == 4);

        oldGate.countDown();

        Eventually.await("the first renewal to come back", () -> h.manager.inFlight() == 1);
        assertThat(h.unsubscribedSids()).as("the stale grant is released").containsExactly(SID_OLD_RENEWED);
        assertThat(h.manager.activeCount()).as("the replacement is still the one renewing").isEqualTo(1);
    }
}
