package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.BlockingWaiter;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.Test;

/** Which addresses are remembered as speakers', and the wait for one that is not yet. */
class KnownSpeakersTest {

    private final ManualTicker ticker = new ManualTicker();
    private final AtomicReference<Set<InetAddress>> current = new AtomicReference<>(Set.of());
    private final AtomicInteger looks = new AtomicInteger();
    /** It never polls: only a signal, or an interrupt, ends its wait. */
    private final BlockingWaiter waiter = new BlockingWaiter();
    private final KnownSpeakers known = new KnownSpeakers(current::get, looks::incrementAndGet, waiter);

    private static InetAddress address(int number) {
        return InetAddress.ofLiteral("10.0." + number / 200 + "." + (number % 200 + 1));
    }

    private static List<InetAddress> addresses(int from, int count) {
        List<InetAddress> made = new ArrayList<>();
        for (int i = from; i < from + count; i++) {
            made.add(address(i));
        }
        return made;
    }

    @Test
    void aSpeakerOfAnEarlierHouseholdIsStillKnown() {
        known.household(List.of(address(1)));
        known.household(List.of(address(2)));

        assertThat(known.now(address(1))).isTrue();
        assertThat(known.now(address(3))).isFalse();
    }

    @Test
    void aSpeakerOfTheCurrentHouseholdIsKnownBeforeItIsTold() {
        current.set(Set.of(address(1)));

        assertThat(known.now(address(1))).isTrue();
    }

    @Test
    void theOneSeenLongestAgoIsForgottenFirst() {
        known.household(addresses(0, KnownSpeakers.REMEMBERED_MOST));
        // The first is seen again, so the second is now the oldest.
        known.household(List.of(address(0)));
        known.household(List.of(address(100)));

        assertThat(known.now(address(1))).isFalse();
        assertThat(known.now(address(0))).isTrue();
        assertThat(known.now(address(2))).isTrue();
        assertThat(known.now(address(100))).isTrue();
    }

    @Test
    void noneOfTheCurrentHouseholdIsForgotten() {
        List<InetAddress> many = addresses(0, KnownSpeakers.REMEMBERED_MOST + 6);

        known.household(many);

        assertThat(many).allMatch(known::now);

        known.household(List.of(address(500)));

        assertThat(many.stream().filter(known::now)).hasSize(KnownSpeakers.REMEMBERED_MOST - 1);
    }

    @Test
    void anAddressNotNamedInTimeIsNotAdmittedAndTheHouseholdIsReadAgain() throws InterruptedException {
        Deadline passed = Deadline.after(ticker, Duration.ZERO);

        assertThat(known.soon(address(1), passed)).isFalse();
        assertThat(looks).hasValue(1);
    }

    @Test
    void aWaitThatHasEndedLeavesTheMemoryToOthers() throws Exception {
        known.soon(address(1), Deadline.after(ticker, Duration.ZERO));
        FutureTask<Boolean> other = new FutureTask<>(() -> {
            known.household(List.of(address(1)));
            return known.now(address(1));
        });

        Thread.ofVirtual().start(other);

        assertThat(other.get(TestPatience.PATIENCE.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
    }

    @Test
    void anAddressNamedWhileItIsWaitedForIsAdmitted() throws Exception {
        Deadline patience = Deadline.after(ticker, Duration.ofSeconds(2));
        FutureTask<Boolean> waiting = new FutureTask<>(() -> known.soon(address(1), patience));
        Thread thread = Thread.ofVirtual().start(waiting);
        try {
            // The household is taken under the lock, so only a wait that has begun can let it in.
            waiter.awaitWaits(1);

            known.household(List.of(address(1)));

            assertThat(waiting.get(TestPatience.PATIENCE.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        } finally {
            thread.interrupt();
        }
    }
}
