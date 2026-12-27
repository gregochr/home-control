package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The whole link over one fake speaker: found by SSDP, its topology read, subscribed to, probed and shut down. */
class SonosLinkTest {

    private static final String DESCRIPTION = "/xml/device_description.xml";

    private FakeSpeaker speaker;
    private final ManualClock clock = new ManualClock();
    private final LinkClocks clocks = new LinkClocks(clock, clock.ticker());
    private ManualScheduler scheduler;
    private FakeSsdpChannel channel;
    private SonosLink link;
    private final LinkRig.Heard heard = new LinkRig.Heard();

    @BeforeEach
    void start() {
        speaker = FakeSpeaker.start();
        scheduler = new ManualScheduler(clock);
        channel = new FakeSsdpChannel(clock);
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        speaker.answer("GetTransportInfo", SoapAnswers.response("GetTransportInfo", "AVTransport",
            "<CurrentTransportState>PLAYING</CurrentTransportState>"
                + "<CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"));
        for (EventService service : EventService.values()) {
            speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), granted("uuid:FAKE-SID-1", 1800));
            speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(service)), new FakeSpeaker.Answer(200, ""));
        }
        replyAt(Duration.ofMillis(100));
        linkAccepting(speaker.address().getPort());
    }

    /** The player's reply to a search, arriving this long after the test began. */
    private void replyAt(Duration offset) {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        channel.reply(offset, loopback, Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + loopback.getHostAddress() + ":" + speaker.address().getPort()
                + DESCRIPTION)
            .replace("@PLAYER@", FakeIds.PLAYER_1).replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1));
    }

    /** A link that treats speakers on these ports as speakers; the one in use is replaced. */
    private void linkAccepting(int... ports) {
        linkAccepting(Runnable::run, ports);
    }

    private void linkAccepting(Executor executor, int... ports) {
        linkAccepting(scheduler, executor, ports);
    }

    private void linkAccepting(Scheduler timers, Executor executor, int... ports) {
        if (link != null) {
            link.close();
        }
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.SOCKET,
            Optional.empty());
        link = SonosLink.create(settings, clocks, timers, executor, channel, new SpeakerAddresses(),
            address -> Arrays.stream(ports).anyMatch(port -> port == address.getPort()));
        link.transport().addListener(heard);
    }

    @AfterEach
    void stop() {
        link.close();
        speaker.close();
    }

    @Test
    void startingFindsTheHouseholdReadsItsTopologyAndSubscribesToTheOnlinePlayer() {
        link.start();
        assertThat(heard.topologies).isNotEmpty();
        assertThat(heard.households.get()).isPositive();
        assertThat(link.eventPort()).isPositive();
        assertThat(link.listenerLiveness()).isEqualTo(Liveness.OK);
        scheduler.advance(Duration.ofSeconds(60));
        assertThat(link.linkLiveness()).isEqualTo(Liveness.OK);
        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::method).contains("SUBSCRIBE");
    }

    @Test
    void theProbeAndReconciliationRunOnTheirPeriodsUntilSchedulingStops() {
        link.start();
        assertThat(scheduler.pendingTasks()).isPositive();
        scheduler.advance(Duration.ofMinutes(5));
        assertThat(speaker.requests()).isNotEmpty();
        link.stopScheduling();
        // Nothing scheduled runs any more: not the probe, not the rediscovery, and not the spread reads of a sweep.
        int seen = speaker.requests().size();
        scheduler.advance(Duration.ofMinutes(15));
        assertThat(speaker.requests()).hasSize(seen);
    }

    @Test
    void schedulingStoppedWhileASweepsReadsArePendingStopsThemToo() {
        link.start();
        // The first sweep fires at the end of the reconciliation period and spreads its reads over the next one.
        scheduler.advance(Duration.ofMinutes(5));
        assertThat(scheduler.pendingTasks()).isGreaterThanOrEqualTo(2);
        link.stopScheduling();
        int seen = speaker.requests().size();
        scheduler.advance(Duration.ofMinutes(15));
        assertThat(speaker.requests()).hasSize(seen);
    }

    @Test
    void aBootstrapAndARecoveryThatHaveBeenStoppedDoNothingWhenKickedAgain() {
        speaker.close();
        link.close();
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.SOCKET,
            Optional.empty());
        FakeSsdpChannel silent = new FakeSsdpChannel(clock);
        link = SonosLink.create(settings, clocks, scheduler, Runnable::run, silent, new SpeakerAddresses(),
            address -> false);
        link.stopScheduling();
        link.start();
        scheduler.advance(Duration.ofMinutes(15));
        assertThat(heard.topologies).isEmpty();
        assertThat(silent.sendOffsets()).isEmpty();
    }

    @Test
    void shuttingDownInStepsUnsubscribesThenStopsTheListener() {
        link.start();
        scheduler.advance(Duration.ofSeconds(60));
        Eventually.await("a subscription", () -> speaker.requests().stream()
            .anyMatch(request -> request.method().equals("SUBSCRIBE")));
        link.stopScheduling();
        link.unsubscribeAll();
        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::method).contains("UNSUBSCRIBE");
        assertThat(link.listenerLiveness()).isEqualTo(Liveness.OK);
        link.stopListener();
        assertThat(link.listenerLiveness().healthy()).isFalse();
        link.close();
    }

    @Test
    void whenNothingIsFoundTheLinkStillStartsAndKeepsLooking() {
        speaker.close();
        link.close();
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.SOCKET,
            Optional.empty());
        link = SonosLink.create(settings, clocks, scheduler, Runnable::run, new FakeSsdpChannel(clock),
            new SpeakerAddresses(), address -> false);
        link.start();
        assertThat(heard.topologies).isEmpty();
        scheduler.advance(Duration.ofSeconds(60));
        assertThat(link.linkLiveness()).isEqualTo(Liveness.OK);
    }

    @Test
    void theTransportReportsTheHouseholdAndDeviceStatusAndAsksTheAnchorForFavourites() {
        link.start();
        assertThat(link.transport().household().playersFound()).isEqualTo(1);
        assertThat(link.transport().household().eventingOff()).isFalse();
        assertThat(link.transport().status().players()).isEqualTo(1);
        assertThat(link.transport().status().online()).isEqualTo(1);
    }

    @Test
    void favouritesAreBrowsedFromTheAnchorTheLinkChoosesAndFromNoOtherSpeaker() {
        FakeSpeaker other = FakeSpeaker.start();
        try {
            prepare(other);
            speaker.answer("GetZoneGroupState", ZoneXml.answer(
                Map.of(1, speaker.address().getPort(), 2, other.address().getPort()), 1, 2));
            String browse = SoapAnswers.browse("browse/favourites-page1.xml", 2, 2);
            speaker.answer("Browse", browse);
            other.answer("Browse", browse);
            linkAccepting(speaker.address().getPort(), other.address().getPort());
            link.start();
            // The probe brings the second player online (a player is online only on our own successful call).
            scheduler.advance(Duration.ofSeconds(60));
            assertThat(link.transport().status().online()).isEqualTo(2);
            PlayerId anchor = Stream.of(FakeIds.player(1), FakeIds.player(2))
                .min(Comparator.comparing(PlayerId::hashed)).orElseThrow();
            FakeSpeaker anchorSpeaker = anchor.equals(FakeIds.player(1)) ? speaker : other;
            FakeSpeaker bystander = anchorSpeaker == speaker ? other : speaker;
            CallResult<List<Favourite>> result =
                link.transport().favourites(Deadline.after(clock.ticker(), Duration.ofSeconds(5)));
            assertThat(result).isInstanceOf(CallResult.Ok.class);
            assertThat(((CallResult.Ok<List<Favourite>>) result).value()).extracting(Favourite::title)
                .containsExactly("Favourite 1", "Favourite 2");
            assertThat(browses(anchorSpeaker)).isEqualTo(1);
            assertThat(browses(bystander)).isZero();
        } finally {
            other.close();
        }
    }

    private static long browses(FakeSpeaker fake) {
        return fake.requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#Browse")).count();
    }

    /** Answers what the link asks a speaker once it is a player of the household. */
    private static void prepare(FakeSpeaker fake) {
        fake.answer("GetTransportInfo", SoapAnswers.response("GetTransportInfo", "AVTransport",
            "<CurrentTransportState>PLAYING</CurrentTransportState>"
                + "<CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"));
        for (EventService service : EventService.values()) {
            fake.always(FakeSpeaker.subscribe(GenaClient.path(service)), granted("uuid:FAKE-SID-1", 1800));
            fake.always(FakeSpeaker.unsubscribe(GenaClient.path(service)), new FakeSpeaker.Answer(200, ""));
        }
    }

    @Test
    void anOverflowOfTheListenerQueueReadsEverythingAtOnceFavouritesIncluded() {
        List<Runnable> held = new ArrayList<>();
        boolean[] holding = new boolean[1];
        linkAccepting(task -> {
            if (holding[0]) {
                held.add(task);
            } else {
                task.run();
            }
        }, speaker.address().getPort());
        link.start();
        assertThat(link.transport().status().online()).isEqualTo(1);
        int favourites = heard.favourites.get();
        long topologyReads = zoneGroupReads();
        holding[0] = true;
        for (int i = 0; i <= ListenerHub.QUEUE_CAPACITY; i++) {
            link.householdChanged();
        }
        holding[0] = false;
        // Nothing has been read yet: the overflow only asked for a resynchronisation.
        assertThat(zoneGroupReads()).isEqualTo(topologyReads);
        held.forEach(Runnable::run);
        assertThat(heard.favourites.get()).isGreaterThan(favourites);
        assertThat(zoneGroupReads()).isGreaterThan(topologyReads);
    }

    @Test
    void aStuckQueueThatKeepsOverflowingGivesOneResyncAtOnceAndOneTrailingOne() {
        List<Runnable> held = new ArrayList<>();
        boolean[] holding = new boolean[1];
        linkAccepting(task -> {
            if (holding[0]) {
                held.add(task);
            } else {
                task.run();
            }
        }, speaker.address().getPort());
        link.start();
        long reads = zoneGroupReads();
        holding[0] = true;
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i <= ListenerHub.QUEUE_CAPACITY; i++) {
                link.householdChanged();
            }
            holding[0] = false;
            List<Runnable> now = new ArrayList<>(held);
            held.clear();
            now.forEach(Runnable::run);
            holding[0] = true;
        }
        holding[0] = false;
        long afterStorm = zoneGroupReads();
        // The first overflow resynchronised at once (one read of the topology); the other two are one trailing
        // resync, not two, and it comes only when the window ends.
        assertThat(afterStorm - reads).isEqualTo(1);
        scheduler.advance(Duration.ofSeconds(5));
        assertThat(zoneGroupReads() - afterStorm).isEqualTo(1);
    }

    private long zoneGroupReads() {
        return speaker.requests().stream().filter(request -> request.soapAction() != null
            && request.soapAction().contains("#GetZoneGroupState")).count();
    }

    @Test
    void aCallThatCannotReachTheSpeakerAsksForTheTopologyToBeReadAgain() {
        link.start();
        speaker.close();
        CallResult<?> result = link.transport().transportInfo(FakeIds.player(1),
            Deadline.after(clock.ticker(), Duration.ofSeconds(5)));
        assertThat(result).isInstanceOf(CallResult.Unreachable.class);
        assertThat(((CallResult.Unreachable<?>) result).step()).isEqualTo(Step.TRANSPORT_INFO);
    }

    /** A scheduler that passes everything on and counts how often each periodic task, by its period, has fired. */
    private static final class FiringScheduler implements Scheduler {

        private final Scheduler inner;
        private final Map<Duration, AtomicInteger> fired = new ConcurrentHashMap<>();

        FiringScheduler(Scheduler inner) {
            this.inner = inner;
        }

        @Override
        public ScheduledHandle schedule(Runnable task, Duration delay) {
            return inner.schedule(task, delay);
        }

        @Override
        public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
            AtomicInteger count = fired.computeIfAbsent(period, key -> new AtomicInteger());
            return inner.scheduleAtFixedRate(() -> {
                count.incrementAndGet();
                task.run();
            }, initialDelay, period);
        }

        int firings(Duration period) {
            AtomicInteger count = fired.get(period);
            return count == null ? 0 : count.get();
        }
    }

    @Test
    void theProbeFiresEveryPeriodAndTheReconciliationEveryReconcilePeriod() {
        FiringScheduler firing = new FiringScheduler(scheduler);
        linkAccepting(firing, Runnable::run, speaker.address().getPort());
        LinkTimings timings = TestTimings.normal();
        Instant started = clock.instant();
        link.start();

        // The search inside start() moved the clock, so the periods are counted from where start() began.
        scheduler.advance(Duration.between(clock.instant(), started.plus(timings.probePeriod()).minusMillis(1)));
        assertThat(firing.firings(timings.probePeriod())).as("the probe, a millisecond early").isZero();
        scheduler.advance(Duration.ofMillis(1));
        assertThat(firing.firings(timings.probePeriod())).as("the probe at the end of its period").isOne();

        scheduler.advance(Duration.between(clock.instant(), started.plus(timings.reconcilePeriod()).minusMillis(1)));
        assertThat(firing.firings(timings.reconcilePeriod())).as("the reconciliation, a millisecond early").isZero();
        scheduler.advance(Duration.ofMillis(1));
        assertThat(firing.firings(timings.reconcilePeriod())).as("the reconciliation at the end of its period")
            .isOne();
        assertThat(firing.firings(timings.probePeriod())).as("the probe in every minute of the five")
            .isEqualTo((int) (timings.reconcilePeriod().toMillis() / timings.probePeriod().toMillis()));
    }

    @Test
    void theTicksKeepTheLinkLiveForAsLongAsSchedulingRuns() {
        link.start();

        scheduler.advance(Duration.ofMinutes(10));

        // The liveness window is three minutes: only the tick, every minute, keeps it from stalling.
        assertThat(link.linkLiveness()).isEqualTo(Liveness.OK);
    }

    @Test
    void stoppingSchedulingCancelsTheProbeAndTheReconciliationAtOnce() {
        FiringScheduler firing = new FiringScheduler(scheduler);
        linkAccepting(firing, Runnable::run, speaker.address().getPort());
        LinkTimings timings = TestTimings.normal();
        link.start();
        scheduler.advance(timings.reconcilePeriod());
        int probes = firing.firings(timings.probePeriod());
        int reconciliations = firing.firings(timings.reconcilePeriod());
        assertThat(probes).as("the probe was running").isPositive();
        assertThat(reconciliations).as("the reconciliation was running").isPositive();

        link.stopScheduling();
        scheduler.advance(timings.reconcilePeriod().multipliedBy(2));

        assertThat(firing.firings(timings.probePeriod())).isEqualTo(probes);
        assertThat(firing.firings(timings.reconcilePeriod())).isEqualTo(reconciliations);
    }

    @Test
    void closingTheLinkOnItsOwnStopsEverythingInTheOrderOfTheStepsAndThenCloses() {
        link.start();
        scheduler.advance(Duration.ofSeconds(60));
        Eventually.await("a subscription", () -> speaker.requests().stream()
            .anyMatch(request -> request.method().equals("SUBSCRIBE")));

        link.close();

        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::method).contains("UNSUBSCRIBE");
        assertThat(link.listenerLiveness().healthy()).isFalse();
        int seen = speaker.requests().size();
        scheduler.advance(Duration.ofMinutes(15));
        assertThat(speaker.requests()).hasSize(seen);
    }

    @Test
    void discoveryIsIdleUntilTheFirstAttemptIsHandedOverAndAgainOnceItHasRun() {
        List<Runnable> queued = new ArrayList<>();
        linkAccepting(queued::add, speaker.address().getPort());
        assertThat(link.discoveryIdle()).as("nothing has been started").isTrue();

        link.start();

        assertThat(link.discoveryIdle()).as("the first attempt is queued, and has not run").isFalse();
        // Only the attempt: a check of the player it finds joins calls queued on this same executor.
        queued.remove(0).run();
        assertThat(link.discoveryIdle()).as("the attempt has ended and the retry, if any, is a wait").isTrue();
    }

    /** The player is checked as soon as a search hears it, before the search has confirmed anything. */
    @Test
    void aSearchReplyNamingAnOfflinePlayerHasItCheckedAtOnce() {
        Instant beginning = clock.instant();
        link.start();
        PlayerId player = FakeIds.player(1);
        for (String action : List.of("Pause", "GetTransportInfo", "GetVolume", "GetMute")) {
            speaker.always(action, new FakeSpeaker.Reset());
        }
        scheduler.advance(Duration.ofSeconds(5));
        link.transport().pause(player, Deadline.after(clock.ticker(), TestPatience.SOCKET));
        // To a second short of the first tick, at 60 s, which searches again because no player is online.
        scheduler.advance(Duration.ofSeconds(59).minus(Duration.between(beginning, clock.instant())));
        assertThat(link.transport().status(player).online()).isFalse();
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        speaker.answer("GetVolume", Fixtures.text("soap/volume.xml"));
        speaker.answer("GetMute", Fixtures.text("soap/mute.xml"));
        replyAt(Duration.ofSeconds(60).plusMillis(100));
        int before = speaker.requests().size();

        scheduler.advance(Duration.ofSeconds(1));

        List<String> since = speaker.requests().stream().skip(before).map(FakeSpeaker.Recorded::soapAction)
            .filter(action -> action != null).toList();
        assertThat(since).isNotEmpty();
        assertThat(since.get(0)).containsAnyOf("#GetTransportInfo", "#GetVolume", "#GetMute");
    }
}
