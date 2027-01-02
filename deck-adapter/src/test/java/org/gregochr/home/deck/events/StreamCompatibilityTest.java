package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.client.follow.Freshness;
import org.gregochr.home.platform.client.follow.LinkState;
import org.gregochr.home.platform.client.follow.StreamEnvironment;
import org.gregochr.home.platform.client.follow.StreamLoop;
import org.gregochr.home.platform.client.follow.StreamSettings;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.LoopbackBinding;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.gregochr.home.streamcompat.CompatApplication;
import org.gregochr.home.streamcompat.CompatBeans;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * The one test that proves the adapter reads what the platform really writes: the {@code id:} lines, the comment
 * heartbeats and the envelope. Pact cannot check streams, so a real starter serves {@code /v1/events} and the
 * adapter's loop follows it: snapshot, two updates, a heartbeat, and a resume after the subscriber is closed, which
 * catches up on the comment that opens every stream.
 */
@Tag("spring")
@SpringBootTest(classes = CompatApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StreamCompatibilityTest {

    private final Semaphore announcements = new Semaphore(0);

    @LocalServerPort
    private int port;

    @Autowired
    private CommandQueues queues;

    @Autowired
    private ManualScheduler scheduler;

    @Autowired
    private SseSessions sessions;

    private StreamLoop loop;

    @AfterEach
    void stop() {
        if (loop != null) {
            loop.close();
        }
    }

    @Test
    void theServerListensOnLoopbackOnly() {
        LoopbackBinding.assertServerIsBoundToLoopback(port);
    }

    private void awaitAnnouncement() throws InterruptedException {
        assertThat(announcements.tryAcquire(1, TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    private static Map<String, Object> room(double brightness) {
        return Map.of("online", true, "on", true, "brightness", brightness);
    }

    @Test
    void theLoopFollowsTheRealStarterThroughAnUpdateAHeartbeatAndAResume() throws Exception {
        queues.updateReported(CompatBeans.HOME, Map.of("online", true));
        queues.updateReported(CompatBeans.LOUNGE, room(10.0));
        Mirror mirror = new Mirror(ServiceName.HUE, 1_000, service -> announcements.release());
        StreamSettings settings = StreamRig.settings(Duration.ofSeconds(5), 1_048_576L);
        Freshness freshness = new Freshness(settings.freshWindow(), scheduler.clock().ticker());
        ParkingWaiter waiter = new ParkingWaiter(scheduler.clock());
        loop = new StreamLoop(MirrorFeed.stream(ServiceName.HUE, URI.create("http://127.0.0.1:" + port + "/v1/events")),
            settings,
            new StreamEnvironment(scheduler.clock().ticker(), scheduler, waiter,
                new FixedRandom(0.5), new LivenessRegistry()), freshness, new MirrorFeed(mirror, "deck"));
        loop.start();

        awaitAnnouncement();
        assertThat(mirror.views()).containsOnlyKeys("rooms/lounge", "bridge/home");
        assertThat(freshness.link()).isEqualTo(LinkState.OK);

        queues.updateReported(CompatBeans.LOUNGE, room(20.0));
        awaitAnnouncement();
        queues.updateReported(CompatBeans.LOUNGE, room(30.0));
        awaitAnnouncement();
        assertThat(((HueGroupView) mirror.view("rooms/lounge").orElseThrow()).reportedBrightness()).isEqualTo(30.0);

        scheduler.advance(Duration.ofSeconds(15));
        StreamRig.until("the platform's heartbeat to arrive",
            () -> freshness.activityAge().isZero());
        // The heartbeat now comes with a ts comment behind it: the stream is as healthy as before
        assertThat(freshness.link()).isEqualTo(LinkState.OK);

        sessions.closeAll(Duration.ofSeconds(2));
        queues.updateReported(CompatBeans.LOUNGE, room(40.0));
        waiter.awaitUntilRecorded(scheduler.clock().instant().plus(Duration.ofSeconds(1)));
        scheduler.advance(Duration.ofSeconds(1));

        awaitAnnouncement();
        assertThat(((HueGroupView) mirror.view("rooms/lounge").orElseThrow()).reportedBrightness()).isEqualTo(40.0);
        // The clock does not move: the comment the platform writes behind the replay is what catches the loop up.
        StreamRig.until("the comment behind the replay", () -> freshness.link() == LinkState.OK);
        assertThat(loop.epochChanges()).as("a resume keeps the epoch").isZero();
    }
}
