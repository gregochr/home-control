package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A grouping read after the lease of its subscription has ended, and before any sweep, is shown and not stood by:
 * whatever changed it may have come with more that was missed (ADR-0025, ADR-0045).
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class LeaseEndedGroupingTest {

    private static final String SID = "uuid:FAKE-SID-1";

    private LossRig rig;

    @AfterEach
    void stop() {
        rig.close();
    }

    /** A speaker sends the first events, and what the household says is then stood by. */
    private void knowsTheGrouping() {
        rig = coupled(speaker -> { });
        sendsFirstEvents(EnumSet.allOf(EventService.class));
        assertThat(rig.home().playersFound()).isEqualTo(1);
        assertThat(rig.home().unknown().names()).doesNotContain("playersFound");
        assertThat(rig.room().unknown().names()).doesNotContain("coordinator", "members");
    }

    private static LossRig coupled(Consumer<FakeSpeaker> script) {
        return new LossRig(Duration.ofSeconds(3), script, clock -> clock.coupleTicker(new ManualTicker()));
    }

    private void sendsFirstEvents(EnumSet<EventService> services) {
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), SID, "2", 33, services);
        Eventually.await("the first events to be handed over", rig.link::listenerIdle);
        rig.gate.drain();
    }

    /** The wall clock passes the end of every lease, with no timer run. */
    private void lapse() {
        rig.clock.jumpTo(rig.clock.instant().plus(Duration.ofHours(1)));
    }

    private String aSecondPlayer() {
        int port = rig.speaker.address().getPort();
        return ZoneXml.answer(Map.of(1, port, 2, port), 1, 2);
    }

    private CallResult<Topology> command() {
        return rig.link.transport().readTopology(FakeIds.player(1),
            Deadline.after(rig.clock.ticker(), TestPatience.NETWORK));
    }

    private long requests(String action) {
        return rig.speaker.requests().stream()
            .filter(request -> String.valueOf(request.soapAction()).contains(action)).count();
    }

    static Stream<Named<Consumer<LeaseEndedGroupingTest>>> readsOfTheGrouping() {
        Consumer<LeaseEndedGroupingTest> event = test -> {
            String body = Fixtures.text("propertyset/propertyset-zonegroup.xml").strip();
            assertThat(LossSpeaker.post(test.rig.speaker, test.rig.link.eventPort(), EventService.ZONE_GROUP_TOPOLOGY,
                SID, 1, body.length(), body)).isEqualTo(200);
            Eventually.await("the event to be handed over", test.rig.link::listenerIdle);
        };
        Consumer<LeaseEndedGroupingTest> command = test ->
            assertThat(test.command()).isInstanceOf(CallResult.Ok.class);
        return Stream.of(Named.of("the read its event asks for", event), Named.of("a command's read", command));
    }

    @ParameterizedTest
    @MethodSource("readsOfTheGrouping")
    void aChangedGroupingReadAfterTheLeaseEndedIsNeverSaidAsKnownUntilSubscribedAgain(
            Consumer<LeaseEndedGroupingTest> read) {
        knowsTheGrouping();
        rig.speaker.answer("GetZoneGroupState", aSecondPlayer());
        int reports = rig.sink.reports().size();
        lapse();

        read.accept(this);
        rig.gate.drain();

        assertThat(rig.home().playersFound()).isEqualTo(2);
        assertThat(rig.home().unknown().names()).contains("playersFound");
        assertThat(rig.room().unknown().names()).contains("coordinator", "members");
        assertThat(rig.sink.reports().subList(reports, rig.sink.reports().size()))
            .extracting(report -> report.state())
            .filteredOn(HomeState.class::isInstance)
            .map(HomeState.class::cast)
            .filteredOn(home -> home.playersFound() == 2)
            .isNotEmpty()
            .allSatisfy(home -> assertThat(home.unknown().names()).contains("playersFound"));

        rig.advance(Duration.ofMinutes(2));
        sendsFirstEvents(EnumSet.of(EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(rig.home().unknown().names()).doesNotContain("playersFound");
        assertThat(rig.room().unknown().names()).doesNotContain("coordinator", "members");
    }

    @Test
    void aLeaseThatEndsWhileTheGroupingIsBeingReadLeavesWhatItBringsNotStoodBy() throws InterruptedException {
        knowsTheGrouping();
        CountDownLatch answer = rig.speaker.gate();
        rig.speaker.always("GetZoneGroupState", new FakeSpeaker.Held(answer,
            new FakeSpeaker.Answer(200, aSecondPlayer())));
        long before = requests("GetZoneGroupState");
        CompletableFuture<CallResult<Topology>> read = new CompletableFuture<>();
        Thread reader = Thread.ofPlatform().start(() -> read.complete(command()));
        Eventually.await("the read to be asked", () -> requests("GetZoneGroupState") > before);

        lapse();
        answer.countDown();
        reader.join(TestPatience.NETWORK.toMillis());

        assertThat(reader.isAlive()).isFalse();
        assertThat(read.join()).isInstanceOf(CallResult.Ok.class);
        assertThat(rig.home().playersFound()).isEqualTo(2);
        assertThat(rig.home().unknown().names()).contains("playersFound");
    }

    /**
     * With its one player offline there is no anchor, and no subscription speaks for a grouping already being read.
     */
    @Test
    void aGroupingReadThatEndsAfterNobodyIsLeftIsNotStoodByThoughNoSubscriptionHasGone() throws InterruptedException {
        knowsTheGrouping();
        CountDownLatch answer = rig.speaker.gate();
        rig.speaker.always("GetZoneGroupState", new FakeSpeaker.Held(answer,
            new FakeSpeaker.Answer(200, aSecondPlayer())));
        long before = requests("GetZoneGroupState");
        CompletableFuture<CallResult<Topology>> read = new CompletableFuture<>();
        Thread reader = Thread.ofPlatform().start(() -> read.complete(command()));
        Eventually.await("the read to be asked", () -> requests("GetZoneGroupState") > before);
        rig.gate.holdAfter(0);
        rig.link.householdChanged();
        rig.gate.assertHeld(1);
        rig.speaker.always("GetVolume", new FakeSpeaker.Reset());
        // the failing call starts after the read, so that the read's answer says nothing of the player's health
        rig.clock.advance(Duration.ofSeconds(1));
        assertThat(rig.link.transport().volume(FakeIds.player(1),
            Deadline.after(rig.clock.ticker(), TestPatience.NETWORK))).isInstanceOf(CallResult.Unreachable.class);

        answer.countDown();
        reader.join(TestPatience.NETWORK.toMillis());
        assertThat(reader.isAlive()).isFalse();
        rig.states.statusChanged(FakeIds.player(1));

        assertThat(rig.home().playersFound()).isEqualTo(2);
        assertThat(rig.home().unknown().names()).contains("playersFound");
        assertThat(rig.room().unknown().names()).contains("coordinator", "members");

        rig.speaker.always("GetVolume", new FakeSpeaker.Answer(200, Fixtures.text("soap/volume.xml")));
        // answered again before the hub goes on, or the checks of a half-answering player never end on a stopped clock
        LossSpeaker.answers(rig.speaker, "1", 20);
        rig.speaker.answer("GetZoneGroupState", aSecondPlayer());
        // the player is back by the time the listeners go on, and the anchor's subscription still speaks
        rig.gate.runNext();

        assertThat(rig.home().unknown().names()).doesNotContain("playersFound");
    }

    /** The same for the list of favourites, which the browse its event asks for brings. */
    @Test
    void aListBrowsedAfterTheLeaseEndedIsNotStoodBy() {
        knowsTheGrouping();
        assertThat(rig.home().unknown().names()).doesNotContain("unresolved");
        rig.speaker.answer("Browse", SoapAnswers.browse("browse/favourites-page1.xml", 2, 2)
            .replace("RINCON", "CHANGED"));
        long before = requests("Browse");
        lapse();

        String body = Fixtures.text("propertyset/propertyset-contentdirectory.xml").strip();
        assertThat(LossSpeaker.post(rig.speaker, rig.link.eventPort(), EventService.CONTENT_DIRECTORY, SID, 1,
            body.length(), body)).isEqualTo(200);
        Eventually.await("the event to be handed over", rig.link::listenerIdle);
        rig.gate.drain();

        assertThat(requests("Browse")).isGreaterThan(before);
        assertThat(rig.home().unknown().names()).contains("unresolved");
        assertThat(rig.room().unknown().names()).contains("favourite");
    }

    @Test
    void aLeaseThatHadEndedAsTheReadBeganCountsThoughTheWallClockIsPutBackBeforeTheAnswer()
            throws InterruptedException {
        knowsTheGrouping();
        CountDownLatch answer = rig.speaker.gate();
        rig.speaker.always("GetZoneGroupState", new FakeSpeaker.Held(answer,
            new FakeSpeaker.Answer(200, aSecondPlayer())));
        long before = requests("GetZoneGroupState");
        lapse();
        CompletableFuture<CallResult<Topology>> read = new CompletableFuture<>();
        Thread reader = Thread.ofPlatform().start(() -> read.complete(command()));
        Eventually.await("the read to be asked", () -> requests("GetZoneGroupState") > before);

        rig.clock.jumpTo(rig.clock.instant().minus(Duration.ofHours(1)));
        answer.countDown();
        reader.join(TestPatience.NETWORK.toMillis());

        assertThat(reader.isAlive()).isFalse();
        assertThat(read.join()).isInstanceOf(CallResult.Ok.class);
        assertThat(rig.home().playersFound()).isEqualTo(2);
        assertThat(rig.home().unknown().names()).contains("playersFound");

        // the subscription is live again, so nothing would sweep it: the loss that was counted asks for itself
        rig.advance(Duration.ofSeconds(2));

        assertThat(rig.home().unknown().names()).doesNotContain("playersFound");
        assertThat(rig.room().unknown().names()).doesNotContain("coordinator", "members");
    }

    /** A browse under no live subscription may rest on a look that is soon out of date: it asks, once. */
    @Test
    void aListLeftUncertainByALapseIsKnownAgainSoonAfterTheClockIsPutBack() {
        knowsTheGrouping();
        lapse();
        browseForItsEvent();
        assertThat(rig.home().unknown().names()).contains("unresolved");
        rig.clock.jumpTo(rig.clock.instant().minus(Duration.ofHours(1)));

        rig.advance(Duration.ofSeconds(2));

        assertThat(rig.home().unknown().names()).doesNotContain("unresolved");
        assertThat(rig.room().unknown().names()).doesNotContain("favourite");
    }

    @Test
    void aLapseThatNoSubscriptionAnswersBrowsesAHandfulOfTimesAndThePollOnceEach() {
        knowsTheGrouping();
        LossSpeaker.subscriptions(rig.speaker, new FakeSpeaker.Answer(500, "", Map.of()));
        long browses = requests("Browse");
        lapse();

        browseForItsEvent();
        rig.advance(Duration.ofSeconds(30));

        // the event's, the one the listeners make at the loss, and the one asked for
        assertThat(requests("Browse")).isEqualTo(browses + 3);
        rig.favourites.request();
        rig.advance(Duration.ofSeconds(20));
        assertThat(requests("Browse")).as("the poll, and nothing after it").isEqualTo(browses + 4);
        assertThat(rig.home().unknown().names()).contains("unresolved");
    }

    @Test
    void aBrowseWithSubscriptionsRefusedFromTheStartCountsNoLossAndAsksNothingMore() {
        rig = coupled(speaker -> LossSpeaker.subscriptions(speaker, new FakeSpeaker.Answer(500, "", Map.of())));
        rig.gate.drain();

        browsedOnceWithNothingCounted();
    }

    @Test
    void aBrowseOfASilentSubscriptionCountsNoLossAndAsksNothingMore() {
        rig = coupled(speaker -> { });
        rig.advance(Duration.ofSeconds(15));
        assertThat(rig.home().eventsSilent()).isTrue();

        browsedOnceWithNothingCounted();
    }

    private void browsedOnceWithNothingCounted() {
        long browses = requests("Browse");
        long losses = rig.link.favouritesLosses();

        rig.favourites.request();
        rig.advance(Duration.ofSeconds(20));

        assertThat(rig.link.favouritesLosses()).isEqualTo(losses);
        assertThat(requests("Browse")).isEqualTo(browses + 1);
    }

    private void browseForItsEvent() {
        String body = Fixtures.text("propertyset/propertyset-contentdirectory.xml").strip();
        assertThat(LossSpeaker.post(rig.speaker, rig.link.eventPort(), EventService.CONTENT_DIRECTORY, SID, 1,
            body.length(), body)).isEqualTo(200);
        Eventually.await("the event to be handed over", rig.link::listenerIdle);
        rig.gate.drain();
    }

    /** With no anchor no subscription speaks for the list, as for the grouping. */
    @Test
    void aBrowseThatEndsWithNoAnchorCountsTheListLost() {
        knowsTheGrouping();
        Consumer<CallResult<List<Favourite>>> browse = rig.states.favourites().reading(
            rig.link::browsedUnderALiveSubscription,
            rig.link::favouritesLosses, rig.link::favouritesHeard, rig.link::favouritesRead);
        long losses = rig.link.favouritesLosses();
        rig.speaker.always("GetVolume", new FakeSpeaker.Reset());
        assertThat(rig.link.transport().volume(FakeIds.player(1),
            Deadline.after(rig.clock.ticker(), TestPatience.NETWORK))).isInstanceOf(CallResult.Unreachable.class);

        browse.accept(new CallResult.Ok<>(List.of()));

        assertThat(rig.link.favouritesLosses()).isEqualTo(losses + 1);
        rig.speaker.always("GetVolume", new FakeSpeaker.Answer(200, Fixtures.text("soap/volume.xml")));
    }

    /** With events the live subscription speaks for the grouping: a command's failed read says nothing. */
    @Test
    void aCommandsFailedReadUnderALiveSubscriptionSaysNothing() {
        knowsTheGrouping();
        long reads = requests("GetZoneGroupState");
        rig.speaker.once("GetZoneGroupState", new FakeSpeaker.Answer(500, ""));

        command();
        rig.advance(Duration.ofSeconds(2));

        assertThat(rig.home().unknown().names()).doesNotContain("playersFound");
        assertThat(rig.room().unknown().names()).doesNotContain("coordinator", "members");
        assertThat(requests("GetZoneGroupState")).isEqualTo(reads + 1);
    }

    @Test
    void aReadBeforeTheFirstGrantCountsNoLossAndAsksNothingMore() {
        rig = coupled(speaker -> LossSpeaker.subscriptions(speaker,
            new FakeSpeaker.Answer(500, "", Map.of())));
        AtomicInteger lost = new AtomicInteger();
        rig.link.transport().addListener(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void lost(Losses losses) {
                if (losses.topology()) {
                    lost.incrementAndGet();
                }
            }
        });
        rig.gate.drain();
        lost.set(0);
        long reads = requests("GetZoneGroupState");
        int requests = rig.speaker.requests().size();

        command();
        rig.gate.drain();

        assertThat(lost).hasValue(0);
        assertThat(requests("GetZoneGroupState")).isEqualTo(reads + 1);
        assertThat(rig.speaker.requests()).hasSize(requests + 1);
        rig.advance(Duration.ofSeconds(30));
        assertThat(requests("GetZoneGroupState")).as("and none of it asked for later").isEqualTo(reads + 1);
    }

    /** A loss counted here is asked for once. With no subscription to answer it, that is the end of it. */
    @Test
    void theOneAskOfALossFindsNoSubscriptionAndAsksNoMore() {
        knowsTheGrouping();
        LossSpeaker.subscriptions(rig.speaker, new FakeSpeaker.Answer(500, "", Map.of()));
        long reads = requests("GetZoneGroupState");
        lapse();

        command();
        rig.advance(Duration.ofSeconds(30));

        assertThat(requests("GetZoneGroupState")).as("the command's, and the one ask").isEqualTo(reads + 2);
        assertThat(rig.home().unknown().names()).contains("playersFound");
    }
}
