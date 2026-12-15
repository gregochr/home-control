package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class SmallLinkTypesTest {

    private static final LinkKey KEY = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);

    @Test
    void aLinkKeyNeedsBothPartsAndNeverPrintsTheRawPlayerId() {
        assertThatThrownBy(() -> new LinkKey(null, EventService.AV_TRANSPORT))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new LinkKey(FakeIds.player(1), null)).isInstanceOf(NullPointerException.class);
        assertThat(KEY.toString()).doesNotContain(FakeIds.PLAYER_1).contains("AV_TRANSPORT");
    }

    @Test
    void linkKeysCompareByPlayerAndService() {
        Set<LinkKey> keys = new HashSet<>();
        keys.add(KEY);
        keys.add(new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT));
        keys.add(new LinkKey(FakeIds.player(1), EventService.RENDERING_CONTROL));
        keys.add(new LinkKey(FakeIds.player(2), EventService.AV_TRANSPORT));
        assertThat(keys).hasSize(3);
    }

    @Test
    void tokenInfoSaysWhetherItsSubscribeIsStillInFlightAndHidesTheSid() {
        InetSocketAddress address = new InetSocketAddress(Ip.doc(1), 1400);
        TokenInfo pending = new TokenInfo(KEY, address, null);
        TokenInfo live = new TokenInfo(KEY, address, "uuid:FAKE-SID-1");
        assertThat(pending.subscribing()).isTrue();
        assertThat(live.subscribing()).isFalse();
        assertThat(pending.toString()).contains("subscribing=true");
        assertThat(live.toString()).contains("subscribing=false").doesNotContain("FAKE-SID").doesNotContain("192.0");
    }

    @Test
    void stateNeverPrintsASidOrAToken() {
        Instant at = Instant.parse("2026-12-05T10:00:00Z");
        Lease lease = new Lease(Deadline.at(Ticker.system(), 0), at);
        assertThat(new SubState.Absent().toString()).doesNotContain("secret");
        assertThat(new SubState.Subscribing("secret-token").toString()).isEqualTo("Subscribing");
        assertThat(new SubState.Active("secret-sid", "secret-token", lease).toString())
            .doesNotContain("secret").contains("lease=Lease[wall=" + at + "]");
        assertThat(new SubState.Renewing("secret-sid", "secret-token", lease, true).toString())
            .doesNotContain("secret").contains("retried=true");
    }

    @Test
    void tokensAreThirtyTwoHexCharactersAndDifferEachTime() {
        String first = Tokens.next();
        String second = Tokens.next();
        assertThat(first).matches("[0-9a-f]{32}");
        assertThat(second).matches("[0-9a-f]{32}").isNotEqualTo(first);
    }

    @Test
    void shutdownWaitReturnsWhenEverythingIsDone() {
        try (LogCapture log = new LogCapture(ShutdownWait.class)) {
            ShutdownWait.await(java.util.List.of(CompletableFuture.completedFuture(null)), 1000);
            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void shutdownWaitGivesUpAtTheBudgetAndSaysSo() {
        try (LogCapture log = new LogCapture(ShutdownWait.class)) {
            ShutdownWait.await(java.util.List.of(new CompletableFuture<>()), 50);
            assertThat(log.messages()).containsExactly(
                "Unsubscribing did not finish within the shutdown budget; the rest are left to expire");
        }
    }

    @Test
    void shutdownWaitReportsAFailureByClass() {
        CompletableFuture<Void> failed = new CompletableFuture<>();
        failed.completeExceptionally(new TimeoutException("secret"));
        try (LogCapture log = new LogCapture(ShutdownWait.class)) {
            ShutdownWait.await(java.util.List.of(failed), 1000);
            assertThat(log.messages()).containsExactly("Unsubscribing failed: TimeoutException");
        }
    }

    @Test
    void aCaptureOfOneClassHearsOnlyThatClassAndNotAnotherComponentLoggingAtTheSameTime() {
        CompletableFuture<Void> failed = new CompletableFuture<>();
        failed.completeExceptionally(new TimeoutException("secret"));
        try (LogCapture log = new LogCapture(ShutdownWait.class)) {
            LoggerFactory.getLogger(MdnsSearch.class).info("a round that an earlier test left running");
            ShutdownWait.await(java.util.List.of(failed), 1000);
            assertThat(log.messages()).containsExactly("Unsubscribing failed: TimeoutException");
        }
    }

    @Test
    void shutdownWaitKeepsAnInterruption() {
        Thread.currentThread().interrupt();
        try {
            ShutdownWait.await(java.util.List.of(new CompletableFuture<>()), 5000);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void productionTimingsHoldTheValuesStep4Fixes() {
        LinkTimings timings = LinkTimings.production();
        assertThat(timings.ssdpSends()).isEqualTo(3);
        assertThat(timings.ssdpInterval()).isEqualTo(Duration.ofMillis(500));
        assertThat(timings.ssdpWindow()).isEqualTo(Duration.ofMillis(3500));
        assertThat(timings.probePeriod()).isEqualTo(Duration.ofSeconds(60));
        assertThat(timings.reconcilePeriod()).isEqualTo(Duration.ofMinutes(5));
        assertThat(timings.renewFraction()).isEqualTo(0.8);
        assertThat(timings.shutdownBudget()).isEqualTo(Duration.ofSeconds(2));
        assertThat(timings.laneCapacity()).isEqualTo(16);
        assertThat(timings.listenerPermits()).isEqualTo(32);
        assertThat(timings.maxBodyBytes()).isEqualTo(256 * 1024);
        assertThat(timings.livenessWindow()).isEqualTo(Duration.ofMinutes(3));
    }

    @Test
    void theWithMethodsChangeOnlyWhatTheyName() {
        LinkTimings base = LinkTimings.production();
        LinkTimings budget = base.withShutdownBudget(Duration.ofMillis(10));
        assertThat(budget.shutdownBudget()).isEqualTo(Duration.ofMillis(10));
        assertThat(budget.withShutdownBudget(base.shutdownBudget())).isEqualTo(base);
        LinkTimings bounds = base.withListenerBounds(2, 100);
        assertThat(bounds.listenerPermits()).isEqualTo(2);
        assertThat(bounds.maxBodyBytes()).isEqualTo(100);
        assertThat(bounds.withListenerBounds(base.listenerPermits(), base.maxBodyBytes())).isEqualTo(base);
        LinkTimings lane = base.withLaneCapacity(3);
        assertThat(lane.laneCapacity()).isEqualTo(3);
        assertThat(lane.withLaneCapacity(base.laneCapacity())).isEqualTo(base);
    }

    @Test
    void linkSettingsCopyTheirSeeds() {
        java.util.List<InetSocketAddress> seeds = new java.util.ArrayList<>();
        seeds.add(new InetSocketAddress(Ip.doc(1), 1400));
        LinkSettings settings = new LinkSettings("", java.util.Optional.empty(), target -> java.util.Optional.empty(),
            new InetSocketAddress(0), seeds, LinkTimings.production(), Duration.ofSeconds(2),
            Optional.empty());
        seeds.clear();
        assertThat(settings.seeds()).hasSize(1);
    }

    @Test
    void roundCopiesItsReplies() {
        java.util.List<SsdpReplies.Found> replies = new java.util.ArrayList<>();
        java.util.Map<SsdpReplies.Rejection, Integer> counts = new java.util.HashMap<>();
        counts.put(SsdpReplies.Rejection.USN, 2);
        SsdpSearch.Round round = new SsdpSearch.Round(replies, 5, counts);
        counts.put(SsdpReplies.Rejection.STATUS, 9);
        replies.add(new SsdpReplies.Found(FakeIds.player(1), FakeIds.HOUSEHOLD_1,
            new InetSocketAddress(Ip.doc(1), 1400)));
        assertThat(round.found()).isEmpty();
        assertThat(round.dropped()).isEqualTo(2);
        assertThat(round.read()).isEqualTo(5);
        assertThat(round.rejected()).containsExactly(java.util.Map.entry(SsdpReplies.Rejection.USN, 2));
        assertThatThrownBy(() -> round.rejected().put(SsdpReplies.Rejection.PORT, 1))
            .isInstanceOf(UnsupportedOperationException.class);
    }
}
