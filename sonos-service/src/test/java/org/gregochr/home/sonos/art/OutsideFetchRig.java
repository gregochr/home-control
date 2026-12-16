package org.gregochr.home.sonos.art;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsidePath;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.testing.FakeOutsideArt;
import org.gregochr.home.sonos.testing.FakeSonos;

/** What the outside fetch tests share: the fake speakers and hosts, a ticker the test moves, and a thread pool. */
final class OutsideFetchRig {

    static final String HOST = "art.example.com";
    static final String OTHER = "other.example.com";

    final FakeSonos sonos = new FakeSonos();
    final FakeOutsideArt outside = new FakeOutsideArt();
    final ManualTicker ticker = new ManualTicker();
    final ExecutorService pool = Executors.newCachedThreadPool();
    /** The rules the redirect is judged by; a test sets it before it builds the fetches. */
    ArtRules rules = ArtRules.defaults();

    /** Frees every gate and thread a test left behind. */
    void stop() {
        outside.unhold();
        sonos.art().unhold();
        pool.shutdownNow();
    }

    ArtLimits limits(int waiters, int slots) {
        return new ArtLimits(TestPatience.SOCKET, TestPatience.SOCKET, slots, 1, waiters, 64, 1024L * 1024,
            Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofSeconds(10));
    }

    ArtFetches fetches(int waiters, int slots) {
        return new ArtFetches(sonos.art(), outside, rules, limits(waiters, slots), ticker);
    }

    ArtFetches fetches(int waiters, int slots, int perMinute) {
        ArtLimits limits = limits(waiters, slots);
        return new ArtFetches(sonos.art(), outside, rules, ticker,
            new FetchSlots(limits, ticker, new WaiterBudget(limits.waiters())), new OutsideRate(ticker, perMinute));
    }

    static OutsideTarget target(String host) {
        return new OutsideTarget(new OutsideHost(host), new OutsidePath("/a.png"));
    }

    Deadline deadline() {
        return Deadline.after(ticker, TestPatience.SOCKET);
    }

    ArtAnswer load(ArtFetches fetches, String host) {
        return fetches.loadOutside(target(host), deadline());
    }
}
