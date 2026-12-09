package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The search window and the resends on the monotonic ticker. The fake channel waits the way the real one does: it
 * moves the clock (and the ticker coupled to it) to the deadline it is given, or past it by up to the granularity it
 * is told, and it records every window it was given and every send. The wall clock is stepped by an hour while the
 * ticker only moves with {@code advance}.
 *
 * <p>Regression pins, which also pass on the wall-clock code: the reply that arrives before a send is due and the
 * window that ends before the next send is due. The rounding itself is pinned in {@code MulticastSsdpChannelTest}.
 */
class SsdpSearchWindowStepTest {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration INTERVAL = Duration.ofMillis(500);
    private static final Duration WINDOW = Duration.ofMillis(3500);

    /** A channel that waits by moving the clock, rounding each wait up to a whole {@code granularity}. */
    private static final class WaitingChannel implements SsdpChannel {

        private final ManualClock clock;
        private final LongSupplier ticker;
        private final Duration granularity;
        private final Runnable beforeFirstWait;
        private final List<Long> windows = new ArrayList<>();
        private final List<Long> sendTicks = new ArrayList<>();
        private final List<Long> replyTicks = new ArrayList<>();
        private boolean stepped;

        WaitingChannel(ManualClock clock, Duration granularity, Runnable beforeFirstWait) {
            this.clock = clock;
            this.ticker = clock.ticker();
            this.granularity = granularity;
            this.beforeFirstWait = beforeFirstWait;
        }

        /** A datagram (one the search drops) arrives {@code offset} after {@code start}, if the wait is still on. */
        WaitingChannel replyAt(long start, Duration offset) {
            replyTicks.add(start + offset.toNanos());
            return this;
        }

        @Override
        public void send(byte[] datagram) {
            sendTicks.add(ticker.getAsLong());
        }

        @Override
        public Optional<Packet> receive(Deadline until) {
            assertThat(until.isOn(ticker)).as("the deadline is on the clock's ticker").isTrue();
            if (!stepped) {
                stepped = true;
                beforeFirstWait.run();
            }
            long left = until.remainingNanos();
            windows.add(left);
            if (!replyTicks.isEmpty() && replyTicks.get(0) - until.tick() <= 0) {
                long reply = replyTicks.remove(0);
                clock.advance(Duration.ofNanos(reply - ticker.getAsLong()));
                return Optional.of(new Packet(InetAddress.getLoopbackAddress(), "not an SSDP reply"));
            }
            if (left > 0) {
                long step = granularity.toNanos();
                clock.advance(Duration.ofNanos(Math.ceilDiv(left, step) * step));
            }
            return Optional.empty();
        }

        @Override
        public void close() {
            // Nothing is open.
        }
    }

    private final ManualClock clock = new ManualClock();

    @BeforeEach
    void coupleTheTicker() {
        clock.coupleTicker(new ManualTicker());
    }

    private void stepWallClock(Duration by) {
        clock.jumpTo(clock.instant().plus(by));
    }

    private SsdpSearch search(WaitingChannel channel, int sends, Duration interval, Duration window) {
        return new SsdpSearch(channel, clock.ticker(), address -> true, sends, interval, window);
    }

    private static List<Long> offsets(List<Long> ticks, long start) {
        return ticks.stream().map(tick -> tick - start).toList();
    }

    @Test
    void aStepForwardsDuringTheWindowDoesNotEndTheRoundOrDropAResend() {
        long start = clock.ticker().getAsLong();
        WaitingChannel channel = new WaitingChannel(clock, Duration.ofNanos(1), () -> stepWallClock(HOUR));
        search(channel, 3, INTERVAL, WINDOW).search();
        assertThat(offsets(channel.sendTicks, start)).containsExactly(0L, INTERVAL.toNanos(),
            2 * INTERVAL.toNanos());
        assertThat(channel.windows).containsExactly(INTERVAL.toNanos(), INTERVAL.toNanos(),
            WINDOW.minus(INTERVAL.multipliedBy(2)).toNanos());
    }

    @Test
    void aStepBackwardsDuringTheWindowDoesNotStretchTheRound() {
        long start = clock.ticker().getAsLong();
        WaitingChannel channel = new WaitingChannel(clock, Duration.ofNanos(1),
            () -> stepWallClock(HOUR.negated()));
        search(channel, 3, INTERVAL, WINDOW).search();
        assertThat(offsets(channel.sendTicks, start)).containsExactly(0L, INTERVAL.toNanos(),
            2 * INTERVAL.toNanos());
        assertThat(channel.windows).hasSize(3);
        assertThat(clock.ticker().getAsLong() - start).as("the round ends with the window")
            .isEqualTo(WINDOW.toNanos());
    }

    @Test
    void aReplyBeforeTheNextSendIsDueDoesNotBringTheSendForward() {
        long start = clock.ticker().getAsLong();
        WaitingChannel channel = new WaitingChannel(clock, Duration.ofNanos(1), () -> { })
            .replyAt(start, Duration.ofMillis(100));
        SsdpSearch.Round round = search(channel, 3, INTERVAL, WINDOW).search();
        assertThat(round.dropped()).isEqualTo(1);
        assertThat(offsets(channel.sendTicks, start)).containsExactly(0L, INTERVAL.toNanos(),
            2 * INTERVAL.toNanos());
        assertThat(channel.windows).containsExactly(INTERVAL.toNanos(), Duration.ofMillis(400).toNanos(),
            INTERVAL.toNanos(), WINDOW.minus(INTERVAL.multipliedBy(2)).toNanos());
    }

    @Test
    void aWindowEndingBeforeTheNextSendIsDueSendsNoMore() {
        long start = clock.ticker().getAsLong();
        WaitingChannel channel = new WaitingChannel(clock, Duration.ofNanos(1), () -> { });
        search(channel, 3, Duration.ofMillis(300), Duration.ofMillis(400)).search();
        assertThat(offsets(channel.sendTicks, start)).as("the second send is due at 300 ms, the third after the end")
            .containsExactly(0L, Duration.ofMillis(300).toNanos());
        assertThat(channel.windows).containsExactly(Duration.ofMillis(300).toNanos(),
            Duration.ofMillis(100).toNanos());
    }

    @Test
    void aWaitThatOvershootsTheWindowToAWholeMillisecondNeitherSpinsNorSendsAfterTheWindow() {
        long start = clock.ticker().getAsLong();
        // Sends are due at 0, 1.0005 ms and 2.001 ms; the window ends at 2.5 ms. The channel rounds each wait up to a
        // whole millisecond, as the real one does, so every wait ends after the moment it was asked to end at.
        Duration interval = Duration.ofNanos(1_000_500);
        WaitingChannel channel = new WaitingChannel(clock, Duration.ofMillis(1), () -> { });
        search(channel, 3, interval, Duration.ofNanos(2_500_000)).search();
        assertThat(offsets(channel.sendTicks, start))
            .as("the third send was due at 2.001 ms; the wait ended at 3 ms, after the window")
            .containsExactly(0L, 2_000_000L);
        assertThat(channel.windows).as("one wait per send, never a spin").containsExactly(1_000_500L, 1_000L);
    }

    private List<Long> sendOffsets(int sends, Duration interval, Duration window) {
        long start = clock.ticker().getAsLong();
        WaitingChannel channel = new WaitingChannel(clock, Duration.ofNanos(1), () -> { });
        search(channel, sends, interval, window).search();
        return offsets(channel.sendTicks, start);
    }

    @Test
    void aResendDueExactlyAtTheWindowEndIsNotSent() {
        assertThat(sendOffsets(3, Duration.ofNanos(1000), Duration.ofNanos(2000))).containsExactly(0L, 1000L);
    }

    @Test
    void aResendDueOneNanosecondInsideTheWindowIsSent() {
        assertThat(sendOffsets(3, Duration.ofNanos(1000), Duration.ofNanos(2001))).containsExactly(0L, 1000L, 2000L);
    }

    @Test
    void noResendIsSentOnceTheConfiguredSendsAreUsedEvenWhenTheIntervalHasPassedAgain() {
        assertThat(sendOffsets(1, Duration.ofNanos(1000), Duration.ofNanos(5000))).containsExactly(0L);
        assertThat(sendOffsets(2, Duration.ofNanos(1000), Duration.ofNanos(5000))).containsExactly(0L, 1000L);
    }

    @Test
    void aReplyAfterTheLastSendWhenTheIntervalHasPassedAgainDoesNotTriggerAnotherSend() {
        long start = clock.ticker().getAsLong();
        WaitingChannel channel = new WaitingChannel(clock, Duration.ofNanos(1), () -> { })
            .replyAt(start, Duration.ofNanos(3000));
        search(channel, 1, Duration.ofNanos(1000), Duration.ofNanos(5000)).search();
        assertThat(offsets(channel.sendTicks, start)).containsExactly(0L);
    }
}
