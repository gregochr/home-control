package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.StderrCapture;
import org.gregochr.home.sonos.upnp.LocalAddresses.Link;
import org.gregochr.home.sonos.upnp.OutsideLookups.Lookup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Resolving an outside host: the name asked for, every address judged, one address pinned, and a bounded pool that a
 * resolver which never answers cannot exhaust beyond its own four threads. The answers are well-known public
 * addresses (the documentation ranges are refused by the rules, so they cannot stand in for an allowed host).
 */
class OutsideLookupsTest {

    private static final OutsideHost HOST = OutsideHost.parse("art.example.com").orElseThrow();
    private static final Duration SHORT = Duration.ofMillis(200);
    private static final InetAddress PUBLIC_V4 = Ip.v4(8, 8, 8, 8);
    private static final InetAddress OTHER_V4 = Ip.v4(8, 8, 4, 4);
    private static final InetAddress PUBLIC_V6 = Ip.v6Groups(0x2606, 0x4700, 0x4700, 0, 0, 0, 0, 0x1111);
    private static final InetAddress PRIVATE_V4 = Ip.v4(10, 0, 0, 1);

    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final AtomicReference<OutsideLookups.NameResolver> behaviour = new AtomicReference<>();
    private final AtomicReference<List<Link>> links = new AtomicReference<>(List.of());
    private final OutsideLookups lookups = new OutsideLookups(name -> {
        asked.add(name);
        return behaviour.get().resolve(name);
    }, new LocalAddresses(links::get));

    @AfterEach
    void stop() {
        lookups.close();
    }

    private static void hang(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while a resolver was held");
        }
    }

    private void answer(InetAddress... addresses) {
        behaviour.set(name -> addresses);
    }

    private Lookup lookup() {
        return lookups.lookup(HOST, Deadline.after(Ticker.system(), TestPatience.NETWORK));
    }

    @Test
    void theNameAskedForIsFullyQualified() {
        answer(PUBLIC_V4);

        lookup();

        assertThat(asked).containsExactly("art.example.com.");
    }

    @Test
    void theFirstAllowedAddressIsPinnedAndIpv4IsPreferred() {
        answer(PUBLIC_V6, PUBLIC_V4, OTHER_V4);
        assertThat(lookup()).isEqualTo(new Lookup.Pinned(PUBLIC_V4));

        answer(OTHER_V4, PUBLIC_V4);
        assertThat(lookup()).isEqualTo(new Lookup.Pinned(OTHER_V4));

        answer(PUBLIC_V6);
        assertThat(lookup()).isEqualTo(new Lookup.Pinned(PUBLIC_V6));
    }

    @Test
    void oneAddressThatIsNotPublicRefusesTheWholeNameNeverJustThatAddress() {
        answer(PUBLIC_V4, PRIVATE_V4);
        assertThat(lookup()).isEqualTo(new Lookup.NoArt());

        answer(PRIVATE_V4, PUBLIC_V4);
        assertThat(lookup()).isEqualTo(new Lookup.NoArt());
    }

    @Test
    void anAddressOnALinkOfTheHostRefusesTheName() {
        links.set(List.of(new Link(Ip.v4(8, 8, 8, 1), 24)));
        answer(PUBLIC_V6, PUBLIC_V4);

        assertThat(lookup()).isEqualTo(new Lookup.NoArt());
    }

    @Test
    void theHostsOwnAddressRefusesTheName() {
        links.set(List.of(new Link(PUBLIC_V6, 128)));
        answer(PUBLIC_V4, PUBLIC_V6);

        assertThat(lookup()).isEqualTo(new Lookup.NoArt());
    }

    @Test
    void noAnswerAndNoNameAreNoArt() {
        answer();
        assertThat(lookup()).isEqualTo(new Lookup.NoArt());

        behaviour.set(name -> null);
        assertThat(lookup()).isEqualTo(new Lookup.NoArt());

        behaviour.set(name -> {
            throw new UnknownHostException("names art.example.com");
        });
        assertThat(lookup()).isEqualTo(new Lookup.NoArt());
    }

    @Test
    void sixteenAnswersAreFineAndSeventeenAreNoArt() {
        InetAddress[] sixteen = new InetAddress[16];
        for (int at = 0; at < sixteen.length; at++) {
            sixteen[at] = Ip.v4(8, 8, 8, at + 10);
        }
        InetAddress[] seventeen = java.util.Arrays.copyOf(sixteen, 17);
        seventeen[16] = PUBLIC_V4;

        answer(sixteen);
        assertThat(lookup()).isEqualTo(new Lookup.Pinned(sixteen[0]));

        answer(seventeen);
        assertThat(lookup()).isEqualTo(new Lookup.NoArt());
    }

    @Test
    void aResolverThatFailsInAnyWayIsNoArtAndNothingIsLeftOver() {
        behaviour.set(name -> {
            throw new IllegalStateException("anything");
        });
        assertThat(lookup()).isEqualTo(new Lookup.NoArt());

        behaviour.set(name -> {
            throw new StackOverflowError();
        });
        assertThat(lookup()).isEqualTo(new Lookup.NoArt());

        answer(PUBLIC_V4);
        assertThat(lookup()).isEqualTo(new Lookup.Pinned(PUBLIC_V4));
    }

    @Test
    void aRebindingResolverIsAskedOnceAndThePinnedAddressIsTheFirstAnswer() {
        AtomicInteger calls = new AtomicInteger();
        behaviour.set(name -> calls.incrementAndGet() == 1 ? new InetAddress[] {PUBLIC_V4}
            : new InetAddress[] {PRIVATE_V4});

        assertThat(lookup()).isEqualTo(new Lookup.Pinned(PUBLIC_V4));
        assertThat(calls).hasValue(1);
    }

    @Test
    void aDeadlineThatHasPassedAsksNothing() {
        answer(PUBLIC_V4);

        assertThat(lookups.lookup(HOST, Deadline.after(Ticker.system(), Duration.ZERO)))
            .isEqualTo(new Lookup.TimedOut());
        assertThat(asked).isEmpty();
    }

    @Test
    void aResolverThatNeverAnswersIsAbandonedAtTheDeadlineAndItsPermitComesBackWhenItReturns() {
        CountDownLatch release = new CountDownLatch(1);
        behaviour.set(name -> {
            hang(release);
            return new InetAddress[] {PUBLIC_V4};
        });
        List<Lookup> hung = new ArrayList<>();
        for (int at = 0; at < OutsideLookups.THREADS; at++) {
            hung.add(lookups.lookup(HOST, Deadline.after(Ticker.system(), SHORT)));
        }

        assertThat(hung).containsOnly(new Lookup.TimedOut());
        assertThat(lookups.lookup(HOST, Deadline.after(Ticker.system(), SHORT))).isEqualTo(new Lookup.Busy());

        release.countDown();
        answer(OTHER_V4);
        Eventually.await("a permit comes back", () -> lookup() instanceof Lookup.Pinned);
    }

    @Test
    void theFifthOutstandingLookupIsBusyWithoutWaitingForItsDeadline() {
        CountDownLatch release = new CountDownLatch(1);
        behaviour.set(name -> {
            hang(release);
            return new InetAddress[] {PUBLIC_V4};
        });
        for (int at = 0; at < OutsideLookups.THREADS; at++) {
            lookups.lookup(HOST, Deadline.after(Ticker.system(), SHORT));
        }
        Deadline far = Deadline.after(Ticker.system(), TestPatience.NETWORK);

        assertThat(lookups.lookup(HOST, far)).isEqualTo(new Lookup.Busy());
        assertThat(far.remaining()).isGreaterThan(TestPatience.NETWORK.dividedBy(2));
        release.countDown();
    }

    @Test
    void aDeadlineThatHasPassedIsTimedOutEvenWhenEveryPermitIsHeld() {
        CountDownLatch release = new CountDownLatch(1);
        behaviour.set(name -> {
            hang(release);
            return new InetAddress[] {PUBLIC_V4};
        });
        for (int at = 0; at < OutsideLookups.THREADS; at++) {
            lookups.lookup(HOST, Deadline.after(Ticker.system(), SHORT));
        }

        assertThat(lookups.lookup(HOST, Deadline.after(Ticker.system(), Duration.ZERO)))
            .isEqualTo(new Lookup.TimedOut());
        release.countDown();
    }

    @Test
    void anInterruptedWaitIsReportedAndKeepsTheInterrupt() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        behaviour.set(name -> {
            started.countDown();
            hang(release);
            return new InetAddress[] {PUBLIC_V4};
        });
        AtomicReference<Lookup> result = new AtomicReference<>();
        AtomicReference<Boolean> interrupted = new AtomicReference<>();
        Thread waiter = new Thread(() -> {
            result.set(lookup());
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        waiter.start();
        assertThat(started.await(TestPatience.SECONDS, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        waiter.interrupt();
        waiter.join(TestPatience.NETWORK.toMillis());
        release.countDown();

        assertThat(result.get()).isEqualTo(new Lookup.Interrupted());
        assertThat(interrupted.get()).isTrue();
    }

    /** An executor that holds every task it is given and hands them back, unrun, when it is shut down. */
    private static final class HoldingExecutor extends AbstractExecutorService {

        private final List<Runnable> held = new CopyOnWriteArrayList<>();
        private final CountDownLatch received = new CountDownLatch(1);

        @Override
        public void execute(Runnable task) {
            held.add(task);
            received.countDown();
        }

        @Override
        public List<Runnable> shutdownNow() {
            List<Runnable> unrun = new ArrayList<>(held);
            held.clear();
            return unrun;
        }

        @Override
        public void shutdown() {
            // Only shutdownNow is used by the lookups.
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, java.util.concurrent.TimeUnit unit) {
            return false;
        }
    }

    @Test
    void aLookupAfterCloseIsBusyAndLeavesNoPermit() {
        answer(PUBLIC_V4);
        lookups.close();

        for (int at = 0; at < OutsideLookups.THREADS + 1; at++) {
            assertThat(lookup()).isEqualTo(new Lookup.Busy());
        }
        assertThat(lookups.availablePermits()).isEqualTo(OutsideLookups.THREADS);
        assertThat(asked).isEmpty();
    }

    @Test
    void aLookupStillQueuedWhenTheLookupsAreClosedIsBusyAtOnceAndGivesItsPermitBack() throws Exception {
        HoldingExecutor held = new HoldingExecutor();
        OutsideLookups queued = new OutsideLookups(name -> {
            asked.add(name);
            return new InetAddress[] {PUBLIC_V4};
        }, new LocalAddresses(List::of), held);
        AtomicReference<Lookup> result = new AtomicReference<>();
        Thread waiter = new Thread(() -> result.set(queued.lookup(HOST, Deadline.after(Ticker.system(),
            TestPatience.NETWORK))));
        waiter.start();
        assertThat(held.received.await(TestPatience.SECONDS, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(queued.availablePermits()).isEqualTo(OutsideLookups.THREADS - 1);

        queued.close();
        waiter.join(TestPatience.NETWORK.toMillis());

        assertThat(waiter.isAlive()).as("the caller was not left to wait for its deadline").isFalse();
        assertThat(result.get()).isEqualTo(new Lookup.Busy());
        assertThat(queued.availablePermits()).isEqualTo(OutsideLookups.THREADS);
        assertThat(asked).isEmpty();
    }

    @Test
    void theProductionLookupsCanBeBuiltAndClosed() {
        try (OutsideLookups production = OutsideLookups.production()) {
            assertThat(production).isNotNull();
        }
    }

    @Test
    void theAddressPinnedCarriesNoNameEvenWhenTheResolverAttachedOne() throws Exception {
        InetAddress named = InetAddress.getByAddress("secret-name.example.com", new byte[] {8, 8, 8, 8});
        assertThat(named.toString()).contains("secret-name");
        answer(named);

        Lookup result = lookup();

        assertThat(result).isEqualTo(new Lookup.Pinned(PUBLIC_V4));
        assertThat(((Lookup.Pinned) result).address().toString()).doesNotContain("secret-name").startsWith("/");
    }

    @Test
    void aResolverFailureThatCarriesTheNameReachesNeitherTheLogNorStderr() {
        behaviour.set(name -> {
            throw new UnknownHostException("secret-name.example.com: Name or service not known");
        });
        try (LogCapture logs = new LogCapture(); StderrCapture stderr = new StderrCapture()) {
            assertThat(lookup()).isEqualTo(new Lookup.NoArt());

            assertThat(String.join(" ", logs.everything())).doesNotContain("secret-name");
            assertThat(stderr.text()).doesNotContain("secret-name");
        }
    }

    @Test
    void theTypesRefuseWhatCannotWork() {
        assertThatThrownBy(() -> new Lookup.Pinned(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new OutsideLookups(null, new LocalAddresses(List::of)))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new OutsideLookups(name -> new InetAddress[0], null))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void anAddressOfTheSameFamilyNeverReplacesTheFirstOne() {
        answer(PUBLIC_V4, OTHER_V4);
        assertThat(lookup()).isEqualTo(new Lookup.Pinned(PUBLIC_V4));

        answer(PUBLIC_V4, PUBLIC_V6);
        assertThat(lookup()).isEqualTo(new Lookup.Pinned(PUBLIC_V4));

        answer(PUBLIC_V6, Ip.v6Groups(0x2606, 0x4700, 0x4700, 0, 0, 0, 0, 0x1112));
        assertThat(lookup()).isEqualTo(new Lookup.Pinned(PUBLIC_V6));
    }

    @Test
    void aResolverRunsOnADaemonThreadSoItNeverHoldsTheProcessOpen() {
        AtomicReference<Boolean> daemon = new AtomicReference<>();
        behaviour.set(name -> {
            daemon.set(Thread.currentThread().isDaemon());
            return new InetAddress[] {PUBLIC_V4};
        });

        lookup();

        assertThat(daemon).hasValue(true);
    }
}
