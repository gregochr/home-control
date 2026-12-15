package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideArtSource.Resolution;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.PlainChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The outside art port over the real lookups: what each lookup outcome becomes. */
class HttpsOutsideSourceTest {

    private static final OutsideHost HOST = OutsideHost.parse("art.example.com").orElseThrow();
    private static final InetAddress PUBLIC_V4 = Ip.v4(8, 8, 8, 8);

    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private HttpsOutsideSource source;

    @AfterEach
    void stop() {
        pool.shutdownNow();
        if (source != null) {
            source.close();
        }
    }

    private HttpsOutsideSource with(OutsideLookups.NameResolver resolver) {
        if (source != null) {
            source.close();
        }
        source = new HttpsOutsideSource(new OutsideLookups(resolver, new LocalAddresses(List::of)),
            new OutsideArtFetcher(PlainChannel.to(1), Duration.ofSeconds(1), 1_024 * 1_024));
        return source;
    }

    private static Deadline far() {
        return Deadline.after(Ticker.system(), TestPatience.SOCKET);
    }

    @Test
    void aNameWhoseAddressesAreAllAllowedIsPinnedToTheFirstOne() {
        assertThat(with(name -> new InetAddress[] {PUBLIC_V4}).resolve(HOST, far()))
            .isEqualTo(new Resolution.Pinned(PUBLIC_V4));
    }

    @Test
    void aNameWithNoAnswerIsARefusedAddress() {
        assertThat(with(name -> {
            throw new UnknownHostException();
        }).resolve(HOST, far())).isEqualTo(new Resolution.Failed(new ArtResult.Refused(ArtRefusal.ADDRESS)));
    }

    @Test
    void aNameWithAnAddressThatIsNotPublicIsARefusedAddress() {
        assertThat(with(name -> new InetAddress[] {PUBLIC_V4, Ip.doc(1)}).resolve(HOST, far()))
            .isEqualTo(new Resolution.Failed(new ArtResult.Refused(ArtRefusal.ADDRESS)));
    }

    @Test
    void aLookupAfterTheLookupsAreClosedIsBusy() {
        HttpsOutsideSource closed = with(name -> new InetAddress[] {PUBLIC_V4});
        closed.close();

        assertThat(closed.resolve(HOST, far())).isEqualTo(new Resolution.Failed(new ArtResult.Busy()));
    }

    @Test
    void aDeadlineThatHasPassedIsATimeOut() {
        ManualTicker ticker = new ManualTicker();
        Deadline passed = Deadline.after(ticker, Duration.ofSeconds(1));
        ticker.advance(Duration.ofSeconds(2));

        assertThat(with(name -> new InetAddress[] {PUBLIC_V4}).resolve(HOST, passed))
            .isEqualTo(new Resolution.Failed(new ArtResult.TimedOut()));
    }

    @Test
    void aWaitingThreadThatIsInterruptedGetsInterrupted() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        HttpsOutsideSource waiting = with(name -> {
            try {
                answer.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new InetAddress[] {PUBLIC_V4};
        });
        Future<Resolution> resolution = pool.submit(() -> {
            Thread.currentThread().interrupt();
            return waiting.resolve(HOST, far());
        });
        try {
            assertThat(resolution.get(TestPatience.SECONDS, TimeUnit.SECONDS))
                .isEqualTo(new Resolution.Failed(new ArtResult.Interrupted()));
        } finally {
            answer.countDown();
        }
    }
}
