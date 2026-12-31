package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.WatchingReports;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * With events on, a read of a player's own source that is answered after the player went offline restores nothing,
 * though its subscription is still held and was live throughout (ADR-0045).
 */
class LateAnswerFromAnOfflinePlayerTest {

    private static final String[] ACTIONS = {"GetHouseholdID", "GetZoneGroupState", "GetTransportInfo",
        "GetPositionInfo", "GetMediaInfo", "GetVolume", "GetMute", "GetOutputFixed", "Browse"};

    /** An answer is held while checks fail by the rig's clock, so a call may wait far longer than usual. */
    private final LossRig rig = new LossRig(Duration.ofMinutes(5));

    @AfterEach
    void stop() {
        rig.close();
    }

    static List<Arguments> sources() {
        return List.of(
            Arguments.of(EventService.RENDERING_CONTROL, List.of("GetVolume", "GetMute", "GetOutputFixed"),
                List.of("volume", "muted", "fixedVolume")),
            Arguments.of(EventService.AV_TRANSPORT,
                List.of("GetTransportInfo", "GetMediaInfo", "GetPositionInfo"),
                List.of("playback", "track", "source")));
    }

    @ParameterizedTest
    @MethodSource("sources")
    void aReadAnsweredLateRestoresNothingAndThePlayerComingBackDoes(EventService service, List<String> calls,
            List<String> members) throws Exception {
        hearsEverything();
        Arrays.stream(ACTIONS).forEach(action -> rig.speaker.always(action, new FakeSpeaker.Reset()));
        rig.advance(Duration.ofSeconds(60));
        assertThat(rig.room().online()).isFalse();
        assertThat(rig.room().unknown().names()).containsAll(members);

        answeredLate(service, calls);

        assertThat(rig.room().online()).isFalse();
        assertThat(rig.room().unknown().names()).containsAll(members);

        LossSpeaker.answers(rig.speaker, "1", 20);
        rig.advance(Duration.ofSeconds(6));

        assertThat(rig.room().online()).isTrue();
        assertThat(rig.room().unknown().names()).doesNotContainAnyElementsOf(members);
    }

    @Test
    void whatStatusChangedAsksWhileTheOldReadStillRunsIsReadAfterTheRefusalWithoutASweep() throws Exception {
        hearsEverything();
        CountDownLatch gate = new CountDownLatch(1);
        rig.speaker.once("GetVolume", new FakeSpeaker.Held(gate, rig.speaker.reply("GetVolume")));
        long asked = asks("GetVolume");
        Thread reading = Thread.ofPlatform().start(() -> {
            rig.link.transport().refresh(FakeIds.player(1), EventService.RENDERING_CONTROL);
            rig.gate.drain();
        });
        WatchingReports.awaitTrue("the old read", () -> asks("GetVolume") > asked);
        Arrays.stream(ACTIONS).filter(action -> !"GetVolume".equals(action))
            .forEach(action -> rig.speaker.always(action, new FakeSpeaker.Reset()));
        rig.advance(Duration.ofSeconds(60));
        assertThat(rig.room().online()).isFalse();
        LossSpeaker.answers(rig.speaker, "1", 20);
        rig.advance(Duration.ofSeconds(6));
        assertThat(rig.room().online()).isTrue();
        assertThat(rig.room().unknown().names()).as("the old read holds the next one up").contains("volume");

        gate.countDown();
        reading.join(TestPatience.NETWORK.toMillis());
        assertThat(reading.isAlive()).isFalse();
        rig.advance(Duration.ofSeconds(1));

        assertThat(rig.room().unknown().names()).doesNotContain("volume", "muted", "fixedVolume");
        assertThat(asks("GetVolume")).as("the old read, and the one asked while it ran").isGreaterThan(asked + 1);
    }

    @Test
    void atStartEverythingHeardIsKnown() {
        hearsEverything();

        assertThat(rig.room().unknown().names()).isEmpty();
    }

    private void hearsEverything() {
        rig.advance(Duration.ofSeconds(5));
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), "uuid:FAKE-SID-1", "1", 20);
        // the listener answers a NOTIFY before it has handled it; each look runs what has reached the rig's gate
        Eventually.await("the first events to be heard", () -> rig.room().unknown().names().isEmpty());
        rig.advance(Duration.ofSeconds(1));
    }

    /**
     * Makes one read of the source whose every call is answered, but only after time in which more checks have
     * failed, so that no answer says the player is back.
     */
    private void answeredLate(EventService service, List<String> calls) throws InterruptedException {
        List<CountDownLatch> gates = calls.stream().map(call -> new CountDownLatch(1)).toList();
        LossSpeaker.answers(rig.speaker, "1", 20);
        List<FakeSpeaker.Reply> answers = calls.stream().map(rig.speaker::reply).toList();
        Arrays.stream(ACTIONS).forEach(action -> rig.speaker.always(action, new FakeSpeaker.Reset()));
        rig.speaker.once(calls.getFirst(), new FakeSpeaker.Held(gates.getFirst(), answers.getFirst()));
        long before = asks(calls.getFirst());
        Thread reading = Thread.ofPlatform().start(() -> {
            rig.link.transport().refresh(FakeIds.player(1), service);
            rig.gate.drain();
        });
        WatchingReports.awaitTrue("the first call", () -> asks(calls.getFirst()) > before);
        for (int call = 0; call < calls.size(); call++) {
            rig.advance(Duration.ofSeconds(90));
            if (call + 1 < calls.size()) {
                String next = calls.get(call + 1);
                long asked = asks(next);
                rig.speaker.once(next, new FakeSpeaker.Held(gates.get(call + 1), answers.get(call + 1)));
                gates.get(call).countDown();
                WatchingReports.awaitTrue("the next call", () -> asks(next) > asked);
            } else {
                gates.get(call).countDown();
            }
        }
        reading.join(TestPatience.NETWORK.toMillis());
        assertThat(reading.isAlive()).isFalse();
        rig.advance(Duration.ofSeconds(1));
    }

    private long asks(String action) {
        return rig.speaker.requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#" + action + "\""))
            .count();
    }
}
