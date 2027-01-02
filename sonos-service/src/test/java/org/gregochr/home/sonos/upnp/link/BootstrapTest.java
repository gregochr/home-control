package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BootstrapTest {

    private static final String DESCRIPTION = "/xml/device_description.xml";

    private LinkRig rig;
    private FakeSpeaker second;
    private final ManualClock searchClock = new ManualClock();
    private ManualScheduler scheduler;
    private FakeSsdpChannel channel;
    private final HouseholdState state = new HouseholdState();
    private final AtomicInteger changes = new AtomicInteger();

    @BeforeEach
    void start() {
        rig = new LinkRig(1);
        second = FakeSpeaker.start();
        scheduler = new ManualScheduler(rig.clock);
        channel = new FakeSsdpChannel(searchClock);
        answer(rig.speaker(1), FakeIds.HOUSEHOLD_1, 1);
        answer(second, FakeIds.HOUSEHOLD_2, 2);
    }

    @AfterEach
    void stop() {
        second.close();
        rig.close();
    }

    private void answer(FakeSpeaker speaker, String household, int number) {
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + household + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(number, speaker.address().getPort()), number));
    }

    private void claim(FakeSpeaker speaker, String player, String household, int offsetMillis) {
        String host = InetAddress.getLoopbackAddress().getHostAddress();
        channel.reply(Duration.ofMillis(offsetMillis), InetAddress.getLoopbackAddress(),
            Fixtures.text("ssdp/reply.txt")
                .replace("@LOCATION@", "http://" + host + ":" + speaker.address().getPort() + DESCRIPTION)
                .replace("@PLAYER@", player).replace("@HOUSEHOLD@", household));
    }

    private Bootstrap bootstrap(String pin, LinkTimings timings, Executor executor) {
        return bootstrap(pin, timings, executor, List.of());
    }

    private Bootstrap bootstrap(String pin, LinkTimings timings, Executor executor,
                                List<InetSocketAddress> seeds) {
        return bootstrap(pin, timings, executor, seeds, rig.transport::readTopology);
    }

    private Bootstrap bootstrap(String pin, LinkTimings timings, Executor executor, List<InetSocketAddress> seeds,
                                Bootstrap.TopologyReader reader) {
        Set<Integer> ports = Set.of(rig.speaker(1).address().getPort(), second.address().getPort());
        HouseholdFinder finder = FinderBuilder.over(rig.calls).ssdp(new SsdpSearch(channel, searchClock.ticker(),
            address -> ports.contains(address.getPort()), timings.ssdpSends(), timings.ssdpInterval(),
            timings.ssdpWindow())).seeds(seeds).policy(address -> ports.contains(address.getPort()))
            .ticker(rig.ticker).confirmTimeout(timings.confirmTimeout()).build();
        return new Bootstrap(finder, state, pin, rig.cache, reader, scheduler, executor, rig.ticker, timings,
            changes::incrementAndGet);
    }

    private int attempts() {
        return channel.sendOffsets().size() / 3;
    }

    @Test
    void aFoundHouseholdIsChosenItsTopologyIsReadAndNothingIsScheduled() {
        claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        bootstrap("", TestTimings.normal(), Runnable::run).kick();
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(state.status(1, Known.of(false), false).discovery()).isEqualTo(Discovery.SSDP);
        assertThat(rig.heard.topologies).hasSize(2);
        assertThat(rig.cache.addressOf(FakeIds.player(1))).contains(rig.speaker(1).address());
        assertThat(scheduler.pendingTasks()).isZero();
        assertThat(changes.get()).isEqualTo(1);
    }

    @Test
    void aSearchThatThrowsStillTellsThatARoundHasEnded() {
        claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        Bootstrap bootstrap = bootstrap("", TestTimings.normal(), Runnable::run, List.of(), (from, deadline, seq) -> {
            throw new IllegalStateException("no topology");
        });

        assertThatThrownBy(bootstrap::kick).isInstanceOf(IllegalStateException.class);

        assertThat(changes.get()).isEqualTo(1);
    }

    @Test
    void aRoundThatHasEndedIsSaidWhetherItFoundAnythingOrNot() {
        assertThat(state.status(0, Known.of(false), false).searched()).isFalse();

        bootstrap("", TestTimings.normal(), Runnable::run).kick();

        assertThat(state.status(0, Known.of(false), false).discovery()).isEqualTo(Discovery.NONE);
        assertThat(state.status(0, Known.of(false), false).searched()).isTrue();
    }

    @Test
    void aHouseholdOnlyMdnsFoundIsChosenAndReportedAsMdns() {
        Set<Integer> ports = Set.of(rig.speaker(1).address().getPort(), second.address().getPort());
        HouseholdFinder finder = FinderBuilder.over(rig.calls).mdns(() -> List.of(new SsdpReplies.Found(
            FakeIds.player(1), FakeIds.HOUSEHOLD_1, rig.speaker(1).address())))
            .policy(address -> ports.contains(address.getPort())).ticker(rig.ticker)
            .confirmTimeout(TestTimings.normal().confirmTimeout())
            .players(address -> Optional.of(FakeIds.player(1))).build();
        new Bootstrap(finder, state, "", rig.cache, rig.transport::readTopology, scheduler, Runnable::run,
            rig.ticker, TestTimings.normal(), changes::incrementAndGet).kick();

        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(state.status(1, Known.of(false), false).discovery()).isEqualTo(Discovery.MDNS);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void whenNothingIsFoundTheWaitStartsAtTheMinimumDoublesAndStopsAtTheMaximum() {
        bootstrap("", TestTimings.rediscovery(Duration.ofSeconds(5), Duration.ofSeconds(7)), Runnable::run).kick();
        assertThat(attempts()).isEqualTo(1);
        assertThat(state.status(0, Known.of(false), false).discovery()).isEqualTo(Discovery.NONE);
        scheduler.advance(Duration.ofMillis(4999));
        assertThat(attempts()).isEqualTo(1);
        scheduler.advance(Duration.ofMillis(1));
        assertThat(attempts()).isEqualTo(2);
        scheduler.advance(Duration.ofMillis(6999));
        assertThat(attempts()).isEqualTo(2);
        scheduler.advance(Duration.ofMillis(1));
        assertThat(attempts()).isEqualTo(3);
        scheduler.advance(Duration.ofMillis(6999));
        assertThat(attempts()).isEqualTo(3);
        scheduler.advance(Duration.ofMillis(1));
        assertThat(attempts()).isEqualTo(4);
        assertThat(changes.get()).isEqualTo(4);
    }

    @Test
    void theWaitResetsAfterASuccess() {
        Bootstrap bootstrap = bootstrap("", TestTimings.rediscovery(Duration.ofSeconds(5), Duration.ofSeconds(7)),
            Runnable::run);
        bootstrap.kick();
        scheduler.advance(Duration.ofMillis(5000));
        assertThat(attempts()).isEqualTo(2);
        claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 4000);
        scheduler.advance(Duration.ofMillis(7000));
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(scheduler.pendingTasks()).isZero();
        // A later loss starts again from the minimum wait.
        bootstrap.kick();
        assertThat(attempts()).isEqualTo(4);
        scheduler.advance(Duration.ofMillis(4999));
        assertThat(attempts()).isEqualTo(4);
        scheduler.advance(Duration.ofMillis(1));
        assertThat(attempts()).isEqualTo(5);
    }

    @Test
    void aKickWhileAnAttemptIsUnderWayDoesNothing() {
        List<Runnable> queued = new ArrayList<>();
        Bootstrap bootstrap = bootstrap("", TestTimings.normal(), queued::add);
        bootstrap.kick();
        bootstrap.kick();
        assertThat(queued).hasSize(1);
    }

    @Test
    void severalHouseholdsWithNoPinChooseNoneAndKeepLooking() {
        claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        claim(second, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 200);
        try (LogCapture log = new LogCapture()) {
            bootstrap("", TestTimings.normal(), Runnable::run).kick();
            assertThat(log.messages()).anyMatch(message -> message.startsWith("No household could be chosen"));
        }
        assertThat(state.chosen()).isNull();
        assertThat(state.status(0, Known.of(false), false).choice()).isEqualTo(HouseholdChoice.AMBIGUOUS);
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
        assertThat(rig.heard.topologies).hasSize(1);
    }

    @Test
    void aPinChoosesItsHouseholdAndTheOtherIsLoggedOnceByHashOnly() {
        claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        claim(second, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 200);
        Bootstrap bootstrap = bootstrap(HouseholdIds.hashed(FakeIds.HOUSEHOLD_2), TestTimings.normal(),
            Runnable::run);
        try (LogCapture log = new LogCapture()) {
            bootstrap.kick();
            claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
            claim(second, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 200);
            bootstrap.kick();
            assertThat(log.messages()).filteredOn(message -> message.startsWith("Another household was found"))
                .hasSize(1);
            assertThat(log.everything()).noneMatch(line -> line.contains(FakeIds.HOUSEHOLD_1)
                || line.contains(FakeIds.HOUSEHOLD_2));
        }
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_2);
        assertThat(rig.cache.addressOf(FakeIds.player(2))).contains(second.address());
    }

    @Test
    void aForeignHouseholdThatAnswersFirstDoesNotKeepThePinnedOnesSeedFromBeingTried() {
        claim(second, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        rig.speaker(1).answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml"));
        Bootstrap bootstrap = bootstrap(HouseholdIds.hashed(FakeIds.HOUSEHOLD_1), TestTimings.normal(),
            Runnable::run, List.of(rig.speaker(1).address()));
        try (LogCapture log = new LogCapture()) {
            bootstrap.kick();
            assertThat(log.messages()).filteredOn(message -> message.startsWith("Another household was found"))
                .hasSize(1);
        }
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(state.status(1, Known.of(false), false).discovery()).isEqualTo(Discovery.SEED);
        assertThat(state.status(1, Known.of(false), false).choice()).isEqualTo(HouseholdChoice.CHOSEN);
        assertThat(rig.cache.addressOf(FakeIds.player(1))).contains(rig.speaker(1).address());
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void withNoPinAndNothingChosenAForeignHouseholdAnsweringSsdpFirstDoesNotHideTheSeededOne() {
        claim(second, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        rig.speaker(1).answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml"));
        bootstrap("", TestTimings.normal(), Runnable::run, List.of(rig.speaker(1).address())).kick();
        assertThat(state.chosen()).isNull();
        assertThat(state.status(0, Known.of(false), false).choice()).isEqualTo(HouseholdChoice.AMBIGUOUS);
        assertThat(rig.heard.topologies).hasSize(1);
    }

    @Test
    void withNoPinAndNoSeedTheHouseholdSsdpFoundIsChosenAsBefore() {
        claim(second, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        bootstrap("", TestTimings.normal(), Runnable::run).kick();
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_2);
    }

    @Test
    void onceAHouseholdIsChosenAForeignOneAnsweringFirstStillLetsTheSeedBeFound() {
        claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        rig.speaker(1).answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml"));
        Bootstrap bootstrap = bootstrap("", TestTimings.normal(), Runnable::run, List.of(rig.speaker(1).address()));
        bootstrap.kick();
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        // Now only the other household answers SSDP; the chosen one's seed is still asked.
        claim(second, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        bootstrap.kick();
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(state.status(1, Known.of(false), false).discovery()).isEqualTo(Discovery.SEED);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aTopologyReadThatFailsIsRetriedLater() {
        claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        rig.speaker(1).fail("GetZoneGroupState", 500, "");
        bootstrap("", TestTimings.normal(), Runnable::run).kick();
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
        assertThat(rig.heard.topologies).hasSize(1);
    }

    @Test
    void anAttemptQueuedBeforeStopDoesNothingWhenItRunsAfterIt() {
        List<Runnable> queued = new ArrayList<>();
        Bootstrap bootstrap = bootstrap("", TestTimings.normal(), queued::add);
        bootstrap.kick();
        bootstrap.stop();
        queued.forEach(Runnable::run);
        assertThat(channel.sendOffsets()).isEmpty();
        bootstrap.kick();
        assertThat(queued).hasSize(1);
    }

    @Test
    void aRetryScheduledBeforeStopDoesNotRunAfterIt() {
        Bootstrap bootstrap = bootstrap("", TestTimings.normal(), Runnable::run);
        bootstrap.kick();
        assertThat(attempts()).isEqualTo(1);
        bootstrap.stop();
        scheduler.advance(Duration.ofMinutes(30));
        assertThat(attempts()).isEqualTo(1);
    }

    @Test
    void aSpeakerRediscoveredAtANewAddressIsReadFromThereAndThePublishedTopologyThenCarriesIt() {
        FakeSpeaker oldHome = rig.speaker(1);
        assertThat(rig.cache.addressOf(FakeIds.player(1))).contains(oldHome.address());
        answer(second, FakeIds.HOUSEHOLD_1, 1);
        claim(second, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        bootstrap("", TestTimings.normal(), Runnable::run).kick();
        assertThat(second.requests()).anyMatch(request -> request.soapAction() != null
            && request.soapAction().contains("#GetZoneGroupState"));
        assertThat(oldHome.requests()).isEmpty();
        assertThat(rig.cache.addressOf(FakeIds.player(1))).contains(second.address());
        assertThat(rig.cache.current().orElseThrow().player(FakeIds.player(1)).orElseThrow().address())
            .isEqualTo(second.address());
    }

    @Test
    void theWaitDoublesFromTheMinimumUpToTheMaximumOnlyWhenDoublingWouldPassIt() {
        bootstrap("", TestTimings.rediscovery(Duration.ofSeconds(5), Duration.ofSeconds(30)), Runnable::run).kick();
        assertThat(attempts()).isEqualTo(1);
        // The waits are 5, 10, 20 and then 30 twice: 40 and 60 would pass the maximum.
        long[] waits = {5, 10, 20, 30, 30};
        int expected = 1;
        for (long wait : waits) {
            scheduler.advance(Duration.ofMillis(wait * 1000 - 1));
            assertThat(attempts()).as("before the %d s wait ends", wait).isEqualTo(expected);
            scheduler.advance(Duration.ofMillis(1));
            expected++;
            assertThat(attempts()).as("after the %d s wait ends", wait).isEqualTo(expected);
        }
    }

    @Test
    void aStoppedBootstrapDoesNotEvenHandAWaitingRetryToTheExecutor() {
        List<Runnable> queued = new ArrayList<>();
        Bootstrap bootstrap = bootstrap("", TestTimings.normal(), queued::add);
        bootstrap.kick();
        queued.remove(0).run();
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
        bootstrap.stop();

        scheduler.advance(Duration.ofMinutes(30));

        assertThat(queued).isEmpty();
    }

    @Test
    void theLastKnownAddressesOfTheCachedTopologyAreSearchedWhenSsdpAndSeedsFindNothing() {
        rig.speaker(1).answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml"));

        bootstrap("", TestTimings.normal(), Runnable::run).kick();

        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(state.status(1, Known.of(false), false).discovery()).isEqualTo(Discovery.SEED);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void anAttemptThatFindsNothingAfterOneThatDidSaysDiscoveryFoundNothing() {
        claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        Bootstrap bootstrap = bootstrap("", TestTimings.normal(), Runnable::run);
        bootstrap.kick();
        assertThat(state.status(1, Known.of(false), false).discovery()).isEqualTo(Discovery.SSDP);
        rig.speaker(1).fail("GetHouseholdID", 500, "");

        bootstrap.kick();

        assertThat(state.status(1, Known.of(false), false).discovery()).isEqualTo(Discovery.NONE);
    }

    @Test
    void aSpeakerFoundAtANewAddressWhoseReadFailsDoesNotOverrideTheTopologysAddress() {
        FakeSpeaker oldHome = rig.speaker(1);
        answer(second, FakeIds.HOUSEHOLD_1, 1);
        second.fail("GetZoneGroupState", 500, "");
        claim(second, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);

        bootstrap("", TestTimings.normal(), Runnable::run).kick();

        assertThat(second.requests()).as("the read was tried at the new address").anyMatch(request ->
            request.soapAction() != null && request.soapAction().contains("#GetZoneGroupState"));
        assertThat(rig.cache.addressOf(FakeIds.player(1))).contains(oldHome.address());
        assertThat(rig.cache.confirmedCount()).as("the confirmation is forgotten, not just ignored").isZero();
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
    }

    @Test
    void aReadThatThrowsStillForgetsTheAddressItWasConfirmedAt() {
        FakeSpeaker oldHome = rig.speaker(1);
        answer(second, FakeIds.HOUSEHOLD_1, 1);
        claim(second, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        List<Optional<InetSocketAddress>> during = new ArrayList<>();
        List<Long> seqs = new ArrayList<>();
        Bootstrap bootstrap = bootstrap("", TestTimings.normal(), Runnable::run, List.of(), (from, deadline, seq) -> {
            during.add(rig.cache.addressOf(from));
            seqs.add(seq);
            throw new IllegalStateException("the read failed");
        });

        assertThatThrownBy(bootstrap::kick).isInstanceOf(IllegalStateException.class);

        assertThat(during).as("during the read the discovered address serves").containsExactly(
            Optional.of(second.address()));
        assertThat(rig.cache.addressOf(FakeIds.player(1))).contains(oldHome.address());
        assertThat(rig.cache.confirmedCount()).isZero();
        assertThat(seqs).hasSize(1);
        assertThat(rig.cache.startRead()).as("the read's number came from the cache").isGreaterThan(seqs.get(0));
    }

    @Test
    void theReadPublishesUnderTheNumberTheConfirmationCarries() {
        answer(second, FakeIds.HOUSEHOLD_1, 1);
        claim(second, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        List<Long> seqs = new ArrayList<>();
        bootstrap("", TestTimings.normal(), Runnable::run, List.of(), (from, deadline, seq) -> {
            seqs.add(seq);
            return rig.transport.readTopology(from, deadline, seq);
        }).kick();
        assertThat(seqs).hasSize(1);
        assertThat(rig.cache.current().orElseThrow().readSeq()).isEqualTo(seqs.get(0));
        assertThat(rig.cache.addressOf(FakeIds.player(1))).contains(second.address());
        assertThat(rig.cache.confirmedCount()).isZero();
    }

    @Test
    void discoveryFindingNothingIsLoggedOnceForARunOfMissesAndAgainAfterAFind() {
        Bootstrap bootstrap = bootstrap("", TestTimings.rediscovery(Duration.ofSeconds(5), Duration.ofSeconds(7)),
            Runnable::run);
        try (LogCapture log = new LogCapture()) {
            bootstrap.kick();
            scheduler.advance(Duration.ofMillis(5000));
            scheduler.advance(Duration.ofMillis(7000));
            assertThat(attempts()).isEqualTo(3);
            assertThat(nothingFound(log)).hasSize(1);
            assertThat(nothingFound(log).get(0)).startsWith("INFO ").contains("PT7S");
            assertThat(log.everything()).as("no address or id").noneMatch(line -> line.contains("127.0.0.1")
                || line.contains(FakeIds.PLAYER_1) || line.contains(FakeIds.HOUSEHOLD_1));

            claim(rig.speaker(1), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
            scheduler.advance(Duration.ofMillis(7000));
            assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
            assertThat(nothingFound(log)).as("a find says nothing").hasSize(1);

            bootstrap.kick();
            assertThat(nothingFound(log)).as("a new run of misses").hasSize(2);
        }
    }

    private static List<String> nothingFound(LogCapture log) {
        return log.events().stream().filter(event -> event.getFormattedMessage().startsWith("Discovery found no"))
            .map(event -> event.getLevel() + " " + event.getFormattedMessage()).toList();
    }

    @Test
    void aSatelliteThatIsTheOnlyClaimBootstrapsTheTopologyReadAndEveryRoomResolves() {
        FakeSpeaker speaker = rig.speaker(1);
        String uuid = FakeIds.PLAYER_1;
        speaker.answer("GetZoneGroupState", SoapAnswers.zoneGroupState("<ZoneGroupState><ZoneGroups>"
            + "<ZoneGroup Coordinator=\"" + uuid + "\" ID=\"" + uuid + ":1\"><ZoneGroupMember UUID=\"" + uuid
            + "\" Location=\"http://" + InetAddress.getLoopbackAddress().getHostAddress() + ":"
            + speaker.address().getPort() + DESCRIPTION + "\" ZoneName=\"Den\" Icon=\"\" Configuration=\"1\""
            + " SoftwareVersion=\"0.0.0-0\" SWGen=\"2\" BootSeq=\"12\"><Satellite UUID=\""
            + FakeIds.player(4).uuid() + "\" Location=\"http://192.0.2.14:1400" + DESCRIPTION
            + "\" ZoneName=\"Den\" Invisible=\"1\"/></ZoneGroupMember></ZoneGroup></ZoneGroups>"
            + "<VanishedDevices></VanishedDevices></ZoneGroupState>"));
        claim(speaker, FakeIds.player(4).uuid(), FakeIds.HOUSEHOLD_1, 100);

        bootstrap("", TestTimings.normal(), Runnable::run).kick();

        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(rig.cache.current()).isPresent();
        assertThat(rig.cache.current().get().players()).extracting(player -> player.id())
            .containsExactly(FakeIds.player(1));
        assertThat(rig.cache.addressOf(FakeIds.player(1))).contains(speaker.address());
        assertThat(rig.cache.addressOf(FakeIds.player(4))).isEmpty();
        assertThat(scheduler.pendingTasks()).isZero();
    }
}
