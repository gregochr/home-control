package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.WatchingReports;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * An event that arrives from a player health does not call usable gives its values and restores nothing, the first of
 * a subscription as any other (ADR-0045): the loss was counted when the player went, and is not counted again.
 */
class EventFromAPlayerNotUsableTest {

    private static final String SID = "uuid:FAKE-SID-1";
    /** How long on the rig's clock until the next check has found a player answering again. */
    private static final Duration BY_THE_NEXT_CHECK = Duration.ofSeconds(10);
    private static final String QUEUE_SOURCE = "x-sonosapi-stream:s0001?sid=254";
    private static final String[] ACTIONS = {"GetHouseholdID", "GetZoneGroupState", "GetTransportInfo",
        "GetPositionInfo", "GetMediaInfo", "GetVolume", "GetMute", "GetOutputFixed", "Browse"};

    /** How a player stops being usable. */
    private enum Way {
        SILENT, REFUSING
    }

    private LossRig rig;

    @AfterEach
    void stop() {
        rig.close();
    }

    private static List<String> members(EventService service) {
        return service == EventService.RENDERING_CONTROL ? List.of("volume", "muted", "fixedVolume")
            : List.of("playback", "track", "source");
    }

    static Stream<Arguments> goings() {
        return Stream.of(Way.values()).flatMap(way -> Stream.of(EventService.RENDERING_CONTROL,
            EventService.AV_TRANSPORT).map(service -> Arguments.of(way, service)));
    }

    private void goes(Way way) {
        Consumer<String> gone = way == Way.SILENT ? action -> rig.speaker.always(action, new FakeSpeaker.Reset())
            : action -> rig.speaker.fail(action, 403, "");
        Arrays.stream(ACTIONS).forEach(gone);
        rig.advance(Duration.ofSeconds(60));
    }

    private void comesBack() {
        LossSpeaker.answers(rig.speaker, "1", 20);
        rig.advance(BY_THE_NEXT_CHECK);
    }

    private void sendsFirst(EventService service) {
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), SID, "7", 33, Set.of(service));
        // the listener answers before it handles: only once its values show is it known what the event did not do
        Eventually.await("the event's values", () -> service == EventService.RENDERING_CONTROL
            ? rig.room().volume() == 33 : "Track 7".equals(rig.room().track().title()));
        rig.advance(Duration.ofSeconds(1));
    }

    private void saysItsValuesAndNoMore(EventService service) {
        assertThat(rig.room().unknown().names()).containsAll(members(service));
        if (service == EventService.RENDERING_CONTROL) {
            assertThat(rig.room().volume()).isEqualTo(33);
        } else {
            assertThat(rig.room().track().title()).isEqualTo("Track 7");
        }
    }

    private void isReadAgain(EventService service) {
        assertThat(rig.room().online()).isTrue();
        assertThat(rig.room().unknown().names()).doesNotContainAnyElementsOf(members(service));
        if (service == EventService.RENDERING_CONTROL) {
            assertThat(rig.room().volume()).isEqualTo(20);
        } else {
            assertThat(rig.room().track().title()).isEqualTo("Track 1");
        }
    }

    @ParameterizedTest
    @MethodSource("goings")
    void aFirstEventThatArrivesAfterThePlayerWentRestoresNothing(Way way, EventService service) {
        rig = new LossRig();
        goes(way);
        assertThat(rig.room().unknown().names()).containsAll(members(service));

        sendsFirst(service);

        saysItsValuesAndNoMore(service);
        comesBack();
        isReadAgain(service);
    }

    @ParameterizedTest
    @EnumSource(value = EventService.class, names = {"RENDERING_CONTROL", "AV_TRANSPORT"})
    void aSubscriptionAskedForBeforeThePlayerWentRestoresNothingByItsFirstEvent(EventService service)
            throws InterruptedException {
        String subscribe = FakeSpeaker.subscribe(GenaClient.path(service));
        rig = new LossRig(Duration.ofMinutes(5), speaker -> speaker.always(subscribe, new FakeSpeaker.Reset()));
        CountDownLatch gate = new CountDownLatch(1);
        rig.speaker.once(subscribe, new FakeSpeaker.Held(gate, SubHarness.granted(SID, 1800)));
        long asked = subscribes(service);
        rig.scheduler.advance(Duration.ofSeconds(10));
        Thread subscribing = Thread.ofPlatform().start(rig.gate::drain);
        WatchingReports.awaitTrue("the SUBSCRIBE", () -> subscribes(service) > asked);
        goes(Way.SILENT);
        gate.countDown();
        subscribing.join(TestPatience.NETWORK.toMillis());
        assertThat(subscribing.isAlive()).isFalse();
        rig.advance(Duration.ofSeconds(1));

        sendsFirst(service);

        saysItsValuesAndNoMore(service);
        comesBack();
        isReadAgain(service);
    }

    private long subscribes(EventService service) {
        return rig.speaker.requests().stream().filter(request -> request.method().equals("SUBSCRIBE")
            && request.path().equals(GenaClient.path(service))).count();
    }

    /**
     * The queue's source is what only an event tells; {@code seq} 0 is the first of the subscription. The title is one
     * no read says, so that its showing proves the event was handled.
     */
    private void namesTheQueuesSource(long seq) {
        String title = "Track 8" + seq;
        String body = LossSpeaker.playingFrom(QUEUE_SOURCE).replace("Track 1", title);
        assertThat(LossSpeaker.post(rig.speaker, rig.link.eventPort(), EventService.AV_TRANSPORT, SID, seq,
            body.length(), body)).isEqualTo(200);
        Eventually.await("the event's title", () -> title.equals(rig.room().track().title()));
        rig.advance(Duration.ofSeconds(1));
    }

    private void comesBackPlayingFromItsQueue() {
        LossSpeaker.answers(rig.speaker, "1", 20);
        rig.speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport", "<CurrentURI>"
            + "x-rincon-queue:" + FakeIds.PLAYER_1 + "#0</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>"));
        rig.advance(BY_THE_NEXT_CHECK);
    }

    @ParameterizedTest
    @EnumSource(Way.class)
    void whatOnlyAFirstEventFromAPlayerThatIsGoneTellsStaysUnknownUntilItIsSaidAgain(Way way) {
        rig = new LossRig();
        goes(way);

        namesTheQueuesSource(0);

        comesBackPlayingFromItsQueue();
        assertThat(rig.room().unknown().names()).contains("item", "streamTitle").doesNotContain("playback");
        namesTheQueuesSource(1);
        assertThat(rig.room().unknown().names()).doesNotContain("item", "streamTitle");
    }

    @ParameterizedTest
    @EnumSource(Way.class)
    void whatAnOrdinaryEventFromAPlayerThatIsGoneTellsIsNotStoodBy(Way way) {
        rig = new LossRig();
        rig.advance(Duration.ofSeconds(5));
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), SID, "1", 20);
        Eventually.await("the first events to be heard", () -> rig.room().unknown().names().isEmpty());
        rig.advance(Duration.ofSeconds(1));
        goes(way);

        namesTheQueuesSource(1);

        comesBackPlayingFromItsQueue();
        assertThat(rig.room().unknown().names()).contains("item", "streamTitle").doesNotContain("playback");
        namesTheQueuesSource(2);
        assertThat(rig.room().unknown().names()).doesNotContain("item", "streamTitle");
    }
}
