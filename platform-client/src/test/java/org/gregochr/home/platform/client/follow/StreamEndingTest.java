package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.client.testing.ClaimingClient;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What holds as a connection ends: what may still reach the handler, what is logged and what a caller can know. */
class StreamEndingTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");

    private final CountDownLatch holding = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private FollowerRig rig;

    @AfterEach
    void stop() throws Exception {
        release.countDown();
        if (rig != null) {
            rig.close();
        }
    }

    private static String snapshot(long seq) {
        return Envelopes.frame(RUN, seq, Envelopes.snapshot("hue", RUN, seq, LOUNGE));
    }

    private static String state(long seq) {
        return Envelopes.frame(RUN, seq,
            Envelopes.state("hue", RUN, seq, "rooms/lounge", Envelopes.HUE_DARK, "null"));
    }

    /** Says it is here, then waits for the release, whatever interrupts it. */
    private void hold() {
        holding.countDown();
        boolean interrupted = false;
        long giveUp = System.nanoTime() + TestPatience.PATIENCE.toNanos();
        while (System.nanoTime() - giveUp < 0) {
            try {
                if (release.await(1, TimeUnit.SECONDS)) {
                    break;
                }
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void awaitHeld() throws InterruptedException {
        assertThat(holding.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).as("held").isTrue();
    }

    @Test
    void aPayloadStillBeingReadWhenTheStreamIsClosedNeverReachesTheHandler() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        LoopBench.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        connection.send(snapshot(1));
        rig.awaitAnnouncements(1);
        AtomicReference<Thread> reading = new AtomicReference<>();
        rig.onTick = () -> {
            if (Thread.currentThread().getName().startsWith("deck-http-hue-") && reading.get() == null) {
                reading.set(Thread.currentThread());
                hold();
            }
        };
        connection.send(state(2));
        awaitHeld();

        rig.loop.close();
        assertThat(rig.disconnects).hasValue(1);
        release.countDown();

        LoopBench.until("the reading thread to have finished with the event", () -> List.of(
            reading.get().getStackTrace()).stream()
            .noneMatch(frame -> frame.getClassName().equals(StreamSink.class.getName())));
        assertThat(rig.seqs()).containsExactly(1L);
    }

    @Test
    void theLastEventIsHandledBeforeTheConnectionIsSaidToBeOver() throws Exception {
        rig = FollowerRig.hue();
        List<String> order = new CopyOnWriteArrayList<>();
        rig.onEvent = event -> order.add("event " + event.seq());
        rig.onDisconnect = () -> order.add("over");
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);

        connection.send(snapshot(1) + state(2));
        connection.end();

        LoopBench.until("the connection to be over", () -> order.contains("over"));
        assertThat(order).containsExactly("event 1", "event 2", "over");
    }

    @Test
    void aPauseDuringTheSnapshotDoesNotHideTheNextOutageFromTheLog() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.status(500, null));
        rig.onEvent = event -> hold();
        try (LogCapture log = new LogCapture()) {
            rig.loop.start();
            rig.reconnect(LoopBench.SECOND);
            rig.server.awaitConnection(1).send(snapshot(1));
            awaitHeld();
            rig.loop.pause();
            release.countDown();
            LoopBench.until("the pause to take effect", () -> rig.loop.parked());
            rig.server.script(FakeEventServer.status(500, null));

            rig.loop.resume();
            rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(LoopBench.SECOND.multipliedBy(2)));

            assertThat(log.messages()).filteredOn(message -> message.startsWith("The hue event stream is down"))
                .hasSize(2);
        }
    }

    @Test
    void aPauseHasTakenEffectOnlyOnceTheHandlerIsDoneAndAResumeBeforeThenOpensNothingBesideIt() throws Exception {
        rig = FollowerRig.hue();
        rig.onEvent = event -> hold();
        rig.loop.start();
        Connection first = rig.server.awaitConnection(1);
        first.send(snapshot(1));
        awaitHeld();

        rig.loop.pause();
        assertThat(rig.loop.parked()).isFalse();
        first.awaitClientGone();
        rig.loop.resume();
        assertThat(rig.server.requests()).hasSize(1);
        release.countDown();

        assertThat(rig.server.awaitRequest(2).headers()).containsEntry("last-event-id", "run1-1");
        assertThat(rig.server.peakOpenStreams()).isEqualTo(1);
        assertThat(rig.loop.parked()).isFalse();
    }

    @Test
    void aLoopThatHasBeenResumedIsNotParkedEvenBeforeItsThreadHasStirred() throws Exception {
        AtomicBoolean holdTheWait = new AtomicBoolean();
        ParkingWaiter[] real = new ParkingWaiter[1];
        rig = FollowerRig.of(LoopBench.hueSettings(), (condition, deadline) -> {
            if (holdTheWait.get()) {
                hold();
            }
            return real[0].awaitUntil(condition, deadline);
        }, () -> { });
        real[0] = rig.waiter;
        rig.loop.pause();
        rig.loop.start();
        LoopBench.until("the loop to be parked", () -> rig.loop.parked());
        holdTheWait.set(true);
        awaitHeld();
        Thread resuming = new Thread(rig.loop::resume, "resumer");
        resuming.start();
        // It blocks as it wakes the held thread, having said by then that the pause is over.
        LoopBench.until("the resume to reach its signal", () -> resuming.getState() == Thread.State.WAITING);

        assertThat(rig.loop.parked()).isFalse();
        release.countDown();
        assertThat(rig.server.awaitRequest(1)).isNotNull();
    }

    @Test
    void aPayloadPastTheParsersBuffersWithEscapesAndNonAsciiArrivesAsWritten() throws Exception {
        rig = FollowerRig.hue();
        String filler = "caf\u00e9 \\\" \\\\ \u2013 \ud83c\udfb5 \\u00e9 ".repeat(2_000);
        String data = "{\"first\":\"" + filler + "\",\"n\":1.50,\"second\":\"" + filler + "\"}";
        assertThat(data.length()).isGreaterThan(32_768 * 2);
        rig.loop.start();

        rig.server.awaitConnection(1).send(snapshot(1)
            + Envelopes.frame(RUN, 2, Envelopes.envelope("other", "hue", null, RUN, 2, data)));
        LoopBench.until("the event", () -> rig.seqs().contains(2L));

        assertThat(rig.given.getLast().data()).isEqualTo(data);
    }

    @Test
    void aRequestCancelledByNobodyHereIsAFailedOpen() throws Exception {
        rig = FollowerRig.hue();
        StreamOrder order = new StreamOrder(event -> StreamHandler.NOTHING, null);
        StreamSession session = new StreamSession(new StreamSession.Parts(ClaimingClient.cancelled(),
            rig.server.eventsUri(), LoopBench.hueSettings(), rig.environment(), order, new EventReader("hue"),
            rig.freshness, () -> { }, new AtomicInteger(), FollowerRig.stream("hue", rig.server.eventsUri()),
            () -> { }, () -> { },
            tick -> { }), order.begin().generation(), null);

        StreamSession.Result result = session.run();

        assertThat(result.end()).isEqualTo(StreamSession.End.OPEN_FAILED);
        assertThat(result.reason()).isEqualTo("cancelled");
        assertThat(session.finished()).isTrue();
    }
}
