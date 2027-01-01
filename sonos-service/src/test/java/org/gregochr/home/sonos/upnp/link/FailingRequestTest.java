package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import ch.qos.logback.classic.Level;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A speaker that fails one request and answers every other goes offline on that request and online on the next answer,
 * and what it is asked on each return must not bring it straight round again. The whole link over one fake speaker or
 * two, on the test's clock, each subscription sent its first event and everything it sets going left to finish after
 * each second.
 *
 * <p>Not here, because it is not bounded: one speaker alone that answers 401 to its grouping or to its favourites,
 * with the other of the two answered after the refusal (ADR-0043, docs/BACKLOG.md).
 *
 * <p>The {@code @Timeout} is a hang guard on the whole test, not a wait for anything: time here is the manual clock's
 * and every real wait inside is {@link TestPatience}'s, so it is not patience and PIT does not shorten it.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class FailingRequestTest {

    /** More than any run that is bounded makes: a run that reaches it is going round without end. */
    private static final int ENDLESS = 2_000;

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final AtomicInteger running = new AtomicInteger();
    /**
     * The clock's ticker, each reading of it a moment later than the last, as a real one's is: what a call started
     * before or after is told by it, and on a ticker that stands still nothing ever starts after a failure.
     */
    private final AtomicLong readings = new AtomicLong();
    private final LongSupplier ticker = () -> clock.ticker().getAsLong() + readings.incrementAndGet();
    private final FakeSpeaker speaker = FakeSpeaker.start();
    private SonosLink link;
    private FirstEvents events;
    private FakeSpeaker.Answer grouping;
    private FakeSpeaker other;

    @AfterEach
    void stop() {
        speaker.close();
        if (other != null) {
            other.close();
        }
        link.close();
    }

    @ParameterizedTest
    @CsvSource({"GetVolume,reset", "GetTransportInfo,reset", "GetMute,reset", "GetOutputFixed,reset",
        "GetZoneGroupState,reset", "GetVolume,401"})
    void aRequestThatAlwaysFailsIsMadeOnlySoOften(String action, String how) {
        startHealthy();
        long quiet = asked(60);
        speaker.always(action, how.equals("reset") ? new FakeSpeaker.Reset() : new FakeSpeaker.Answer(401, ""));

        try (LogCapture log = new LogCapture()) {
            takeOfflineAndBack(action);
            long failing = asked(60);

            assertThat(failing).as("requests in a minute, %s when healthy", quiet).isLessThan(150);
            assertThat(log.events().stream().filter(event -> event.getLevel() == Level.WARN)).hasSizeLessThan(40);
        }
    }

    /** One speaker, and the healthy one of the two things its events ask for is answered after the failing one. */
    @ParameterizedTest
    @CsvSource({"GetZoneGroupState", "Browse"})
    void aSpeakerThatResetsWhatItsOwnEventsAskForIsAskedOnlySoOften(String action) {
        startHealthy();
        speaker.always(action, new FakeSpeaker.Reset());
        answerTheOtherLast(action);

        takeOfflineAndBack(action);

        assertThat(asked(60)).isLessThan(150);
        assertThat(events.answeredLast()).as("rounds with the other's answer after the reset").isPositive();
    }

    /** Two speakers: the anchor moves to the other, and the one that refuses is asked nothing more of the kind. */
    @ParameterizedTest
    @CsvSource({"GetZoneGroupState,401", "Browse,401", "Browse,reset"})
    void anAnchorOfTwoThatFailsWhatItsOwnEventsAskForIsLeft(String action, String how) {
        startHealthy();
        FakeSpeaker second = joins();
        speaker.always(action, how.equals("reset") ? new FakeSpeaker.Reset() : new FakeSpeaker.Answer(401, ""));
        long before = askedOfTheFirst(action);

        // what a command's own call would do: the anchor is asked
        if ("Browse".equals(action)) {
            link.transport().favourites(later());
        } else {
            link.transport().readTopology(FakeIds.player(1), later());
        }
        asked(10);
        long refused = askedOfTheFirst(action);

        assertThat(refused).as("the anchor was asked, and failed").isGreaterThan(before);
        assertThat(asked(60)).isLessThan(150);
        assertThat(askedOfTheFirst(action)).isEqualTo(refused);
        assertThat(second.requests()).as("the other speaker has taken the grouping over")
            .anyMatch(request -> "SUBSCRIBE".equals(request.method()) && request.path()
                .equals(GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY)));
    }

    private long askedOfTheFirst(String action) {
        return speaker.requests().stream().filter(request -> request.soapAction() != null
            && request.soapAction().endsWith("#" + action + "\"")).count();
    }

    @Test
    void aReadThatIsWaitingIsNotMadeOnceTheLinkHasStopped() {
        startHealthy();
        takeOfflineAndBack("GetTransportInfo");
        settle();
        takeOfflineAndBack("GetTransportInfo");
        settle();

        link.stopScheduling();
        // a full read alone asks this
        long read = fullReads();
        asked(30);

        assertThat(fullReads()).isEqualTo(read);
    }

    /**
     * What commands' own calls would do: a call is reset, and repeated once as a stale connection is, which takes the
     * player offline, and the next is answered, which brings it back. From there on only what the link asks for itself
     * is counted.
     */
    private void takeOfflineAndBack(String action) {
        if (!"GetVolume".equals(action)) {
            speaker.once("GetVolume", new FakeSpeaker.Reset());
            speaker.once("GetVolume", new FakeSpeaker.Reset());
        }
        link.transport().volume(FakeIds.player(1), later());
        settle();
        if ("GetMute".equals(action)) {
            link.transport().transportInfo(FakeIds.player(1), later());
        } else {
            link.transport().mute(FakeIds.player(1), later());
        }
    }

    private void answerTheOtherLast(String failing) {
        String healthy = "Browse".equals(failing) ? "GetZoneGroupState" : "Browse";
        events.answerLast(speaker, healthy, "Browse".equals(healthy) ? OneSpeaker.favourites() : grouping);
    }

    /** A second speaker comes into the household, as the grouping of both then says. */
    private FakeSpeaker joins() {
        other = FakeSpeaker.start();
        OneSpeaker.answers(other);
        grouping = new FakeSpeaker.Answer(200, ZoneXml.answer(
            Map.of(1, speaker.address().getPort(), 2, other.address().getPort()), 1, 2));
        speaker.always("GetZoneGroupState", grouping);
        other.always("GetZoneGroupState", grouping);
        events.of(other);
        link.transport().readTopology(FakeIds.player(1), later());
        asked(60);
        return other;
    }

    private Deadline later() {
        return Deadline.after(ticker, TestPatience.NETWORK);
    }

    /** The requests the speakers get while this many seconds pass. */
    private long asked(int seconds) {
        long before = events.requests();
        for (int second = 0; second < seconds; second++) {
            settle();
            scheduler.advance(Duration.ofSeconds(1));
        }
        settle();
        return events.requests() - before;
    }

    private long fullReads() {
        return speaker.requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#GetOutputFixed"))
            .count();
    }

    private void settle() {
        idle();
        events.deliver(ENDLESS);
    }

    private void idle() {
        Eventually.await("what the link set going to end",
            () -> running.get() == 0 || events.requests() > ENDLESS);
    }

    private void startHealthy() {
        OneSpeaker.answers(speaker);
        grouping = new FakeSpeaker.Answer(200,
            ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        InetAddress loopback = InetAddress.getLoopbackAddress();
        int port = speaker.address().getPort();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.of(TestPatience.SOCKET,
                Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(5)), TestPatience.SOCKET,
            Optional.empty());
        SsdpChannel channel = OneSpeaker.searchAnsweredOnce(clock, loopback, Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + loopback.getHostAddress() + ":" + port + "/xml/device_description.xml")
            .replace("@PLAYER@", FakeIds.PLAYER_1).replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1));
        Executor counted = task -> {
            running.incrementAndGet();
            Thread.ofVirtual().start(() -> {
                try {
                    task.run();
                } finally {
                    running.decrementAndGet();
                }
            });
        };
        link = SonosLink.create(settings, new LinkClocks(clock, ticker), scheduler, counted, channel,
            new SpeakerAddresses(), address -> address.getPort() == port
                || other != null && address.getPort() == other.address().getPort());
        link.transport().addListener(new FavouritesCache(counted, link.transport()::favourites, ticker,
            TestPatience.NETWORK, () -> result -> { }));
        link.start();
        events = new FirstEvents(link.eventPort(), this::idle, () -> running.get() == 1);
        events.of(speaker);
        asked(30);
    }
}
