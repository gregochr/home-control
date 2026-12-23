package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Who is woken by what: every wait here ends only on a signal, never on its deadline. */
class StationSignalTest {

    private static final byte[] SOME = Frames.audio(Codec.AAC, 3, 20);

    private interface Call<T> {

        T call() throws InterruptedException;
    }

    private final Rig rig = new Rig();
    private final List<Thread> waiting = new ArrayList<>();
    private final Stuck stuck = new Stuck();

    @BeforeEach
    void signalsOnly() {
        rig.signalsOnly = true;
    }

    @AfterEach
    void stop() {
        stuck.close();
        waiting.forEach(Thread::interrupt);
        rig.close();
    }

    /** Starts a call that waits, and returns once it is waiting. */
    private <T> CompletableFuture<T> waits(Call<T> call) throws InterruptedException {
        CompletableFuture<T> result = new CompletableFuture<>();
        waiting.add(Thread.ofVirtual().start(() -> {
            try {
                result.complete(call.call());
            } catch (InterruptedException e) {
                result.completeExceptionally(e);
            }
        }));
        assertThat(rig.signalWaits.tryAcquire(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).as("a wait").isTrue();
        return result;
    }

    private static <T> T woken(CompletableFuture<T> result) {
        try {
            return result.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        } catch (java.util.concurrent.ExecutionException | TimeoutException e) {
            throw new AssertionError("The waiter was not woken", e);
        }
    }

    private Deadline longAfter() {
        return Deadline.after(rig.ticker, Duration.ofMinutes(5));
    }

    /** A connection whose read stays put whatever is done to it. */
    private void stuckUpstream(byte[] before) {
        ScriptedUpstream.Connection connection = rig.upstream.connection();
        if (before.length > 0) {
            connection.data(before);
        }
        connection.then((self, into, timeout) -> {
            stuck.here();
            return -1;
        });
    }

    @Test
    void audioWakesAWaitingListener() throws InterruptedException {
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        rig.upstream.connection().gate(gate).data(SOME);
        Listener listener = rig.station().listen(Rig.SPEAKER).orElseThrow();
        CompletableFuture<Optional<Chunk>> next = waits(() -> listener.next(longAfter()));
        gate.release();
        assertThat(woken(next)).isPresent();
    }

    @Test
    void aVerdictWakesWhoWaitsForIt() throws InterruptedException {
        stuckUpstream(new byte[0]);
        Station station = rig.station();
        CompletableFuture<Verdict> verdict = waits(() -> station.awaitVerdict(longAfter()));
        station.judge(Verdict.SUITABLE);
        assertThat(woken(verdict)).isEqualTo(Verdict.SUITABLE);
    }

    @Test
    void anUnsuitableVerdictEndsAWaitingListener() throws InterruptedException {
        stuckUpstream(new byte[0]);
        Station station = rig.station();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        CompletableFuture<Optional<Chunk>> next = waits(() -> listener.next(longAfter()));
        station.judge(Verdict.UNSUITABLE);
        assertThat(woken(next)).isEmpty();
        assertThat(listener.ended()).isTrue();
    }

    @Test
    void closingWakesAListenerBeforeTheThreadHasStopped() throws InterruptedException {
        stuckUpstream(new byte[0]);
        Station station = rig.station();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        stuck.awaitReached();
        CompletableFuture<Optional<Chunk>> next = waits(() -> listener.next(longAfter()));
        CompletableFuture.runAsync(station::close);
        assertThat(woken(next)).isEmpty();
        assertThat(listener.ended()).isTrue();
        assertThat(rig.stations.pulls(station)).isTrue();
    }

    @Test
    void closingEndsAWaitForAudioAndAClosedStationIsNotFlowing() throws InterruptedException {
        stuckUpstream(SOME);
        Station station = rig.station();
        station.listen(Rig.SPEAKER).orElseThrow();
        stuck.awaitReached();
        assertThat(station.flowing()).isTrue();
        CompletableFuture<Verdict> verdict = waits(() -> station.awaitVerdict(longAfter()));
        CompletableFuture.runAsync(station::close);
        assertThat(woken(verdict)).isEqualTo(Verdict.PENDING);
        assertThat(station.flowing()).isFalse();
    }

    @Test
    void givingAStationUpEndsAWaitForItsAudio() throws InterruptedException {
        for (int refused = 0; refused < 30; refused++) {
            rig.upstream.connection().refused();
        }
        Station station = rig.station();
        // The station's thread needs the lock to give up, so the wait has begun before it does.
        CompletableFuture<Boolean> audio = waits(() -> station.awaitAudio(longAfter()));
        assertThat(woken(audio)).isFalse();
        assertThat(rig.stations.pulls(station)).isFalse();
    }

    @Test
    void aThreadThatDiesEndsItsListenersAndTheAudioStopsFlowing() throws InterruptedException {
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        rig.upstream.connection().data(SOME).gate(gate).then((connection, into, timeout) -> {
            throw new AssertionError("a fault no code of ours should catch");
        });
        Station station = rig.station();
        Listener listener = station.listen(Rig.SPEAKER).orElseThrow();
        gate.awaitReached();
        rig.read(listener, SOME.length);
        assertThat(station.flowing()).isTrue();
        CompletableFuture<Optional<Chunk>> next = waits(() -> listener.next(longAfter()));
        gate.release();
        assertThat(woken(next)).isEmpty();
        assertThat(listener.ended()).isTrue();
        assertThat(station.flowing()).isFalse();
        assertThat(station.held()).isEmpty();
    }
}
