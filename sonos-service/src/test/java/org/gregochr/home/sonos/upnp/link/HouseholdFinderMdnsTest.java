package org.gregochr.home.sonos.upnp.link;

import org.gregochr.home.platform.core.testing.Bounded;
import org.slf4j.MDC;
import org.gregochr.home.sonos.device.LinkThreads;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Finding speakers by SSDP and mDNS at once: both rounds run together, a claim is confirmed once however many sources
 * made it, results are kept by source, and SSDP is preferred. The households are asked of each address through a seam.
 */
class HouseholdFinderMdnsTest {

    private static final int PORT = 1400;

    private final SpeakerClient client = new SpeakerClient(Ticker.system(), TestPatience.SOCKET,
        TestPatience.SOCKET, 1_000_000);
    private final Map<InetSocketAddress, Integer> asked = new ConcurrentHashMap<>();

    @AfterEach
    void stop() {
        client.close();
    }

    private static SsdpReplies.Found claim(int number, String household) {
        return new SsdpReplies.Found(FakeIds.player(number), household, new InetSocketAddress(Ip.doc(number), PORT));
    }

    private static SsdpReplies.Found numbered(int number) {
        return new SsdpReplies.Found(new PlayerId(MdnsRig.player(number)), FakeIds.HOUSEHOLD_1,
            new InetSocketAddress(Ip.doc(number), PORT));
    }

    private HouseholdFinder finder(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns,
                                   Duration timeout, Function<InetSocketAddress, Optional<String>> answers) {
        SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
            new ZoneGroupStateParser(address -> true), new TransportStates());
        return FinderBuilder.over(calls).ssdp(ssdp).mdns(mdns).policy(address -> address.getPort() == PORT)
            .confirmTimeout(timeout).householdOf(address -> {
                asked.merge(address, 1, Integer::sum);
                return answers.apply(address);
            }).build();
    }

    private HouseholdFinder finder(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns) {
        return finder(ssdp, mdns, TestPatience.SOCKET, address -> Optional.of(FakeIds.HOUSEHOLD_1));
    }

    @Test
    void aSpeakerOnlyMdnsHeardIsFoundAndReportedAsMdns() {
        HouseholdFinder.Result result = finder(List::of, () -> List.of(claim(1, FakeIds.HOUSEHOLD_1)))
            .find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.MDNS);
        assertThat(result.confirmed()).containsExactly(claim(1, FakeIds.HOUSEHOLD_1));
    }

    @Test
    void aSpeakerOnlySsdpHeardIsStillReportedAsSsdp() {
        HouseholdFinder.Result result = finder(() -> List.of(claim(1, FakeIds.HOUSEHOLD_1)), List::of)
            .find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).containsExactly(claim(1, FakeIds.HOUSEHOLD_1));
    }

    @Test
    void whenBothFindTheSameSpeakerItIsConfirmedOnceAndReportedAsSsdp() {
        HouseholdFinder.Result result = finder(() -> List.of(claim(1, FakeIds.HOUSEHOLD_1)),
            () -> List.of(claim(1, FakeIds.HOUSEHOLD_1))).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).containsExactly(claim(1, FakeIds.HOUSEHOLD_1));
        assertThat(asked).containsOnly(Map.entry(new InetSocketAddress(Ip.doc(1), PORT), 1));
    }

    @Test
    void anSsdpClaimIsPreferredToAnMdnsOneAsTheFirstConfirmedForTheHousehold() {
        HouseholdFinder.Result result = finder(() -> List.of(claim(1, FakeIds.HOUSEHOLD_1)),
            () -> List.of(claim(2, FakeIds.HOUSEHOLD_1), claim(1, FakeIds.HOUSEHOLD_1)))
            .find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).containsExactly(claim(1, FakeIds.HOUSEHOLD_1), claim(2, FakeIds.HOUSEHOLD_1));
    }

    @Test
    void onlyTheFirstConfirmedClaimOfAHouseholdIsKeptForEachSource() {
        HouseholdFinder.Result result = finder(List::of, () -> List.of(claim(1, FakeIds.HOUSEHOLD_1),
            claim(2, FakeIds.HOUSEHOLD_1), claim(3, FakeIds.HOUSEHOLD_1))).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.confirmed()).containsExactly(claim(1, FakeIds.HOUSEHOLD_1));
        assertThat(asked).hasSize(3);
    }

    @Test
    void anMdnsClaimIsPassedOverWhenItsHostDoesNotConfirmIt() {
        HouseholdFinder.Result result = finder(List::of, () -> List.of(claim(1, FakeIds.HOUSEHOLD_1),
            claim(2, FakeIds.HOUSEHOLD_1)), TestPatience.SOCKET,
            address -> address.getAddress().equals(Ip.doc(2)) ? Optional.of(FakeIds.HOUSEHOLD_1) : Optional.empty())
            .find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.confirmed()).containsExactly(claim(2, FakeIds.HOUSEHOLD_1));
    }

    @Test
    void aClaimOfAnAddressThatAnswersWithAnotherHouseholdIsNotConfirmed() {
        HouseholdFinder.Result result = finder(List::of, () -> List.of(claim(1, FakeIds.HOUSEHOLD_1)),
            TestPatience.SOCKET, address -> Optional.of(FakeIds.HOUSEHOLD_2))
            .find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(result.confirmed()).isEmpty();
    }

    @Test
    void whenSsdpConfirmsOnlyAHouseholdThatIsNotWantedMdnsConfirmingTheWantedOneDecidesTheMethod() {
        HouseholdFinder.Result result = finder(() -> List.of(claim(1, FakeIds.HOUSEHOLD_2)),
            () -> List.of(claim(2, FakeIds.HOUSEHOLD_1)), TestPatience.SOCKET,
            address -> Optional.of(address.getAddress().equals(Ip.doc(1)) ? FakeIds.HOUSEHOLD_2
                : FakeIds.HOUSEHOLD_1)).find(List.of(), FakeIds.HOUSEHOLD_1::equals);

        assertThat(result.method()).isEqualTo(Discovery.MDNS);
        assertThat(result.confirmed()).containsExactly(claim(1, FakeIds.HOUSEHOLD_2), claim(2, FakeIds.HOUSEHOLD_1));
    }

    @Test
    void whenNeitherConfirmsTheWantedHouseholdTheOneSsdpConfirmedStillNamesTheMethod() {
        HouseholdFinder.Result result = finder(() -> List.of(claim(1, FakeIds.HOUSEHOLD_2)),
            () -> List.of(claim(2, FakeIds.HOUSEHOLD_2)), TestPatience.SOCKET,
            address -> Optional.of(FakeIds.HOUSEHOLD_2)).find(List.of(), FakeIds.HOUSEHOLD_1::equals);

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
    }

    @Test
    void whenOnlyMdnsConfirmedAnUnwantedHouseholdItNamesTheMethod() {
        HouseholdFinder.Result result = finder(List::of, () -> List.of(claim(2, FakeIds.HOUSEHOLD_2)),
            TestPatience.SOCKET, address -> Optional.of(FakeIds.HOUSEHOLD_2))
            .find(List.of(), FakeIds.HOUSEHOLD_1::equals);

        assertThat(result.method()).isEqualTo(Discovery.MDNS);
        assertThat(result.confirmed()).containsExactly(claim(2, FakeIds.HOUSEHOLD_2));
    }

    @Test
    void neitherSourceFindingAnythingGivesNoneAndAsksNobody() {
        HouseholdFinder.Result result = finder(List::of, List::of).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(result.confirmed()).isEmpty();
        assertThat(asked).isEmpty();
    }

    @Test
    void sixtyFourClaimsFromEachSourceNamingDeadHostsFinishWithinOneBudgetAndAreAllAsked() {
        List<SsdpReplies.Found> fromSsdp = new java.util.ArrayList<>();
        List<SsdpReplies.Found> fromMdns = new java.util.ArrayList<>();
        for (int i = 1; i <= 64; i++) {
            fromSsdp.add(numbered(i));
            fromMdns.add(numbered(64 + i));
        }
        CountDownLatch allAsked = new CountDownLatch(128);

        HouseholdFinder.Result result = finder(() -> fromSsdp, () -> fromMdns, TestPatience.SOCKET, address -> {
            allAsked.countDown();
            try {
                // Returns only once every address has been asked at the same time, which a serial ask could not.
                allAsked.await(TestPatience.NETWORK.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Optional.empty();
        }).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(result.confirmed()).isEmpty();
        assertThat(asked).hasSize(128);
    }

    @Test
    void theTwoRoundsRunAtTheSameTimeNotOneAfterTheOther() {
        CountDownLatch ssdpStarted = new CountDownLatch(1);
        CountDownLatch mdnsStarted = new CountDownLatch(1);
        AtomicBoolean ssdpSawMdns = new AtomicBoolean();
        AtomicBoolean mdnsSawSsdp = new AtomicBoolean();

        finder(() -> {
            ssdpStarted.countDown();
            ssdpSawMdns.set(await(mdnsStarted));
            return List.of();
        }, () -> {
            mdnsStarted.countDown();
            mdnsSawSsdp.set(await(ssdpStarted));
            return List.of();
        }).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(ssdpSawMdns).isTrue();
        assertThat(mdnsSawSsdp).isTrue();
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(TestPatience.NETWORK.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Test
    void aSearchThatThrowsFindsNothingAndLeavesTheOthersClaimsAndLogsOnlyItsClass() {
        try (LogCapture log = new LogCapture(HouseholdFinder.class)) {
            HouseholdFinder.Result result = finder(() -> {
                throw new IllegalStateException("secret-detail 192.0.2.1");
            }, () -> List.of(claim(1, FakeIds.HOUSEHOLD_1))).find(List.of(), HouseholdFinderTest.ANY);

            assertThat(result.method()).isEqualTo(Discovery.MDNS);
            assertThat(log.messages()).contains("The SSDP search failed and found nothing: IllegalStateException");
            assertThat(log.everything()).noneMatch(line -> line.contains("secret-detail") || line.contains("192.0.2"));
        }
    }

    @Test
    void anMdnsSearchThatThrowsLeavesSsdpAlone() {
        try (LogCapture log = new LogCapture(HouseholdFinder.class)) {
            HouseholdFinder.Result result = finder(() -> List.of(claim(1, FakeIds.HOUSEHOLD_1)), () -> {
                throw new IllegalStateException("boom");
            }).find(List.of(), HouseholdFinderTest.ANY);

            assertThat(result.method()).isEqualTo(Discovery.SSDP);
            assertThat(log.messages()).contains("The mDNS search failed and found nothing: IllegalStateException");
        }
    }

    @Test
    void theSearchesAreNeverInterruptedWhenTheCallerIs() throws InterruptedException {
        CountDownLatch bothStarted = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger finished = new AtomicInteger();
        AtomicInteger interruptedRounds = new AtomicInteger();
        AtomicBoolean callerStillInterrupted = new AtomicBoolean();
        Supplier<List<SsdpReplies.Found>> round = () -> {
            bothStarted.countDown();
            try {
                release.await(TestPatience.NETWORK_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interruptedRounds.incrementAndGet();
            }
            finished.incrementAndGet();
            return List.of();
        };
        HouseholdFinder finder = finder(round, round);
        Thread caller = new Thread(() -> {
            finder.find(List.of(), HouseholdFinderTest.ANY);
            callerStillInterrupted.set(Thread.currentThread().isInterrupted());
        });

        caller.start();
        assertThat(bothStarted.await(TestPatience.NETWORK.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS))
            .isTrue();
        caller.interrupt();
        release.countDown();
        Bounded.join(caller, TestPatience.NETWORK);

        assertThat(finished.get()).isEqualTo(2);
        assertThat(interruptedRounds.get()).isZero();
        assertThat(callerStillInterrupted).isTrue();
    }

    @Test
    void aClaimAskedOfByBothSourcesIsAskedOnceAcrossTheWholeSearch() {
        Set<InetSocketAddress> same = Set.of(new InetSocketAddress(Ip.doc(1), PORT));

        finder(() -> List.of(claim(1, FakeIds.HOUSEHOLD_1)), () -> List.of(claim(1, FakeIds.HOUSEHOLD_1)))
            .find(List.of(), HouseholdFinderTest.ANY);

        assertThat(asked.keySet()).isEqualTo(same);
        assertThat(asked.values()).containsExactly(1);
    }

    @Test
    void theConfirmationOfBothSourcesIsLoggedAsOneLine() {
        try (LogCapture log = new LogCapture(HouseholdFinder.class)) {
            finder(() -> List.of(claim(1, FakeIds.HOUSEHOLD_1)), () -> List.of(claim(2, FakeIds.HOUSEHOLD_1)))
                .find(List.of(), HouseholdFinderTest.ANY);

            assertThat(log.messages()).containsExactly("Discovery claims confirmed=2 asked=2 answered=2 "
                + "contradicted=0");
            assertThat(log.events()).extracting(event -> event.getLevel()).containsExactly(Level.DEBUG);
        }
    }

    @Test
    void bothRoundsRunOnLinkThreadsThatCarryTheCallersLogContext() {
        AtomicReference<Boolean> ssdpMarked = new AtomicReference<>();
        AtomicReference<Boolean> mdnsMarked = new AtomicReference<>();
        AtomicReference<String> ssdpContext = new AtomicReference<>();
        AtomicReference<String> mdnsContext = new AtomicReference<>();
        MDC.put("test-key", "test-value");
        try {
            finder(() -> {
                ssdpMarked.set(LinkThreads.isLinkThread());
                ssdpContext.set(MDC.get("test-key"));
                return List.of();
            }, () -> {
                mdnsMarked.set(LinkThreads.isLinkThread());
                mdnsContext.set(MDC.get("test-key"));
                return List.of();
            }).find(List.of(), HouseholdFinderTest.ANY);
        } finally {
            MDC.clear();
        }

        assertThat(ssdpMarked.get()).isTrue();
        assertThat(mdnsMarked.get()).isTrue();
        assertThat(ssdpContext.get()).isEqualTo("test-value");
        assertThat(mdnsContext.get()).isEqualTo("test-value");
    }
}
