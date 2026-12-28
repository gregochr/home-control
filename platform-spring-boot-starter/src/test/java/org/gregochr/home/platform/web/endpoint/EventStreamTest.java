package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.fixture.LampController;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.fixture.SseClient;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;

/** The event stream over a real server: snapshot first, then changes in order, resumable, with heartbeats. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ManualTime.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class EventStreamTest {

    /** A heartbeat's two comment lines, as the client fixture gives them: the second says the service's time. */
    private static final String HEARTBEAT = "heartbeat\nts \\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z";

    private static final String LOOPBACK = "127.0.0.1";

    private final List<SseClient> clients = new ArrayList<>();
    /** Shared by the tests: the lamp keeps its state between them, and a change to the same value publishes nothing. */
    private static final AtomicInteger COUNTER = new AtomicInteger();

    @LocalServerPort
    private int port;

    @Autowired
    private CommandQueues queues;

    @Autowired
    private ManualScheduler scheduler;

    @Autowired
    private SubscriberSlots slots;

    @Autowired
    private SseSessions sessions;

    @AfterEach
    void disconnect() throws Exception {
        for (SseClient client : clients) {
            client.close();
        }
        clients.clear();
        sessions.closeAll(Duration.ofSeconds(2));
        await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(TestPatience.NETWORK)
            .until(() -> slots.held(LOOPBACK) == 0);
    }

    private SseClient connect(String lastEventId) throws Exception {
        SseClient client = SseClient.open(port, lastEventId);
        clients.add(client);
        assertThat(client.status()).isEqualTo(200);
        return client;
    }

    /**
     * Changes the desk lamp's reported state, which publishes one {@code state} event. A subscriber replaces a
     * {@code state} event it has not sent yet, so a test takes each event before it changes the lamp again.
     */
    private void flip() {
        queues.updateReported(LampController.lamp("desk"), Map.of("power", "v" + COUNTER.incrementAndGet()));
    }

    private static long seq(SseClient.Frame frame) {
        return ((Number) JsonPath.read(frame.data(), "$.seq")).longValue();
    }

    private static String type(SseClient.Frame frame) {
        return JsonPath.read(frame.data(), "$.type");
    }

    @Test
    void theStreamOpensWithASnapshotThenCarriesChangesInOrder() throws Exception {
        SseClient client = connect(null);
        SseClient.Frame snapshot = client.nextEvent();
        assertThat(type(snapshot)).isEqualTo("snapshot");
        assertThat(JsonPath.<String>read(snapshot.data(), "$.service")).isEqualTo("lamp");
        assertThat(JsonPath.<Map<String, Object>>read(snapshot.data(), "$.data.resources"))
            .containsKeys("lamps/desk", "lamps/hall");
        assertThat(snapshot.id()).isEqualTo(JsonPath.read(snapshot.data(), "$.epoch") + "-" + seq(snapshot));

        flip();
        SseClient.Frame first = client.nextEvent();
        flip();
        SseClient.Frame second = client.nextEvent();
        assertThat(type(first)).isEqualTo("state");
        assertThat(JsonPath.<String>read(first.data(), "$.resource")).isEqualTo("lamps/desk");
        assertThat(seq(first)).isEqualTo(seq(snapshot) + 1);
        assertThat(seq(second)).isEqualTo(seq(first) + 1);
        assertThat(second.id()).isEqualTo(JsonPath.read(second.data(), "$.epoch") + "-" + seq(second));
    }

    @Test
    void resumingInsideTheRingReplaysOnlyWhatWasMissed() throws Exception {
        SseClient first = connect(null);
        first.nextEvent();
        flip();
        SseClient.Frame seen = first.nextEvent();
        flip();
        SseClient.Frame missedOne = first.nextEvent();
        flip();
        SseClient.Frame missedTwo = first.nextEvent();

        SseClient resumed = connect(seen.id());
        SseClient.Frame replayOne = resumed.nextEvent();
        SseClient.Frame replayTwo = resumed.nextEvent();
        assertThat(replayOne.id()).isEqualTo(missedOne.id());
        assertThat(replayTwo.id()).isEqualTo(missedTwo.id());
        assertThat(type(replayOne)).isEqualTo("state");
    }

    /** The clock never moves in these three tests, so the comment can only be the one that opening writes. */
    @Test
    void resumingWithNothingMissedSendsTheHeadersAndACommentAtOnce() throws Exception {
        SseClient first = connect(null);
        SseClient.Frame snapshot = first.nextEvent();

        SseClient resumed = connect(snapshot.id());

        assertThat(resumed.next().comment()).matches(HEARTBEAT);
    }

    @Test
    void aFreshStreamIsSentACommentBehindItsSnapshot() throws Exception {
        SseClient client = connect(null);

        assertThat(type(client.next())).isEqualTo("snapshot");
        assertThat(client.next().comment()).matches(HEARTBEAT);
    }

    @Test
    void aResumedStreamIsSentItsCommentBehindTheReplayAndBeforeLaterChanges() throws Exception {
        SseClient first = connect(null);
        SseClient.Frame seen = first.nextEvent();
        flip();
        SseClient.Frame missed = first.nextEvent();

        SseClient resumed = connect(seen.id());

        assertThat(resumed.next().id()).isEqualTo(missed.id());
        assertThat(resumed.next().comment()).matches(HEARTBEAT);
        flip();
        assertThat(resumed.next().id()).isEqualTo(first.nextEvent().id());
    }

    @Test
    void resumingFromAnotherRunStartsOverWithASnapshot() throws Exception {
        SseClient client = connect("not-this-run-5");
        assertThat(type(client.nextEvent())).isEqualTo("snapshot");
    }

    @Test
    void resumingFromBeyondTheRingStartsOverWithASnapshot() throws Exception {
        SseClient first = connect(null);
        first.nextEvent();
        flip();
        SseClient.Frame old = first.nextEvent();
        for (int i = 0; i < 1100; i++) {
            flip();
        }
        SseClient resumed = connect(old.id());
        SseClient.Frame frame = resumed.nextEvent();
        assertThat(type(frame)).isEqualTo("snapshot");
        assertThat(seq(frame)).isGreaterThan(seq(old) + 1000);
    }

    @Test
    void aHeartbeatCommentArrivesEveryFifteenSeconds() throws Exception {
        SseClient client = connect(null);
        client.nextEvent();
        assertThat(client.next().comment()).as("the opening comment").matches(HEARTBEAT);
        scheduler.advance(Duration.ofSeconds(15));
        SseClient.Frame heartbeat = client.next();
        assertThat(heartbeat.isComment()).isTrue();
        assertThat(heartbeat.comment()).matches(HEARTBEAT);
        scheduler.advance(Duration.ofSeconds(15));
        assertThat(client.next().comment()).matches(HEARTBEAT);
    }

    @Test
    void aClientThatDisconnectsReleasesItsSlotOnTheNextWrite() throws Exception {
        SseClient client = connect(null);
        client.nextEvent();
        assertThat(slots.held(LOOPBACK)).isEqualTo(1);
        assertThat(sessions.count()).isEqualTo(1);
        client.close();
        await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(10)).atMost(TestPatience.NETWORK)
            .until(() -> {
                flip();
                return slots.held(LOOPBACK) == 0;
            });
        await().atMost(TestPatience.NETWORK).until(() -> sessions.count() == 0);
    }

    @Test
    void closingEveryStreamAtShutdownEndsTheClients() throws Exception {
        SseClient client = connect(null);
        client.nextEvent();
        sessions.closeAll(Duration.ofSeconds(2));
        await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(10)).atMost(TestPatience.NETWORK)
            .until(client::ended);
        assertThat(client.failure()).isNull();
        assertThat(slots.held(LOOPBACK)).isZero();
    }
}
