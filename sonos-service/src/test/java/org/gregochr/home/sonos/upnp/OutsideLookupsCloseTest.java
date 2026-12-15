package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.StderrCapture;
import org.gregochr.home.sonos.upnp.OutsideLookups.Lookup;
import org.junit.jupiter.api.Test;

/** Closing the lookups, the address they pin, and what a failing resolver leaves behind. */
class OutsideLookupsCloseTest {

    private static final OutsideHost HOST = OutsideHost.parse("art.example.com").orElseThrow();
    private static final InetAddress PUBLIC_V4 = Ip.v4(8, 8, 8, 8);

    private final List<String> asked = new CopyOnWriteArrayList<>();

    private Lookup lookup(OutsideLookups lookups) {
        return lookups.lookup(HOST, Deadline.after(Ticker.system(), TestPatience.NETWORK));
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
    void aLookupStillQueuedWhenTheLookupsAreClosedIsBusyAtOnceAndGivesItsPermitBack() throws Exception {
        HoldingExecutor held = new HoldingExecutor();
        OutsideLookups queued = new OutsideLookups(name -> {
            asked.add(name);
            return new InetAddress[] {PUBLIC_V4};
        }, new LocalAddresses(List::of), held);
        AtomicReference<Lookup> result = new AtomicReference<>();
        Thread waiter = new Thread(() -> result.set(lookup(queued)));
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
        try (OutsideLookups lookups = new OutsideLookups(name -> new InetAddress[] {named},
            new LocalAddresses(List::of))) {
            Lookup result = lookup(lookups);

            assertThat(result).isEqualTo(new Lookup.Pinned(PUBLIC_V4));
            assertThat(((Lookup.Pinned) result).address().toString()).doesNotContain("secret-name").startsWith("/");
        }
    }

    @Test
    void aResolverFailureThatCarriesTheNameReachesNeitherTheLogNorStderr() {
        OutsideLookups failing = new OutsideLookups(name -> {
            throw new UnknownHostException("secret-name.example.com: Name or service not known");
        }, new LocalAddresses(List::of));
        try (failing; LogCapture logs = new LogCapture(); StderrCapture stderr = new StderrCapture()) {
            assertThat(lookup(failing)).isEqualTo(new Lookup.NoArt());

            assertThat(String.join(" ", logs.everything())).doesNotContain("secret-name");
            assertThat(stderr.text()).doesNotContain("secret-name");
        }
    }
}
