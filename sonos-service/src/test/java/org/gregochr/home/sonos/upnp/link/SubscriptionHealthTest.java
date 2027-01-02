package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.Test;

/** What the SUBSCRIBEs, the renewals and the NOTIFYs tell player health. */
class SubscriptionHealthTest {

    private static final PlayerId PLAYER = SubHarness.PLAYER;
    private static final LinkKey OTHER = new LinkKey(PLAYER, EventService.RENDERING_CONTROL);
    private static final String SID = "uuid:FAKE-SID-1";
    /** The limit of a call that is to run out; long enough for a loopback answer. */
    private static final Duration LIMIT = Duration.ofMillis(500);

    private static LinkTimings quick() {
        return TestTimings.of(LIMIT, Duration.ofSeconds(2), Duration.ofMinutes(5), Duration.ofMinutes(5));
    }

    @Test
    void twoSubscribesStalledTogetherAskForOneCheckAndCountOnce() {
        try (SubHarness h = new SubHarness(quick(), true)) {
            h.health.reachable(PLAYER, h.health.mark(PLAYER));
            AtomicInteger checks = new AtomicInteger();
            SpeakerChecks<String> speakerChecks = new SpeakerChecks<>(h.clock.ticker(), h.scheduler, Runnable::run,
                h.health::tracks, h.health::mark, (player, mark) -> {
                    checks.incrementAndGet();
                    // The speaker does not answer the check either.
                    h.health.silent(player, mark);
                    return "checked";
                });
            h.health.watch(speakerChecks);
            for (EventService service : EventService.values()) {
                h.speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)),
                    new Held(h.speaker.gate(), new Answer(200, "")));
            }
            h.ensure();
            h.manager.ensure(OTHER, h.address(), 1);
            Eventually.await("both to run out", () -> h.seen("SUBSCRIBE").size() == 2 && h.manager.inFlight() == 0);
            assertThat(checks).hasValue(1);
            assertThat(h.health.status(PLAYER).online()).isTrue();
        }
    }

    @Test
    void aRenewalThatRunsOutOnlyAsksForACheck() {
        try (SubHarness h = new SubHarness(quick(), false)) {
            h.grant(SID, 1800);
            h.ensure();
            h.speaker.always(FakeSpeaker.subscribe(SubHarness.PATH),
                new Held(h.speaker.gate(), new Answer(200, "")));
            RecordedAsks asked = new RecordedAsks();
            h.health.watch(asked);
            h.manager.renew(SubHarness.KEY, h.manager.generationOf(SubHarness.KEY));
            assertThat(asked.calls).containsExactly("ask");
            assertThat(h.health.status(PLAYER).online()).isTrue();
        }
    }

    @Test
    void aRenewalThatRunsOutOnceAndIsThenGrantedLosesNothing() {
        try (SubHarness h = new SubHarness(quick(), false)) {
            h.grant(SID, 1800);
            h.ensure();
            h.lost.clear();
            h.speaker.once(FakeSpeaker.subscribe(SubHarness.PATH),
                new Held(h.speaker.gate(), new Answer(200, "")));
            h.manager.renew(SubHarness.KEY, h.manager.generationOf(SubHarness.KEY));
            assertThat(h.lost).as("one try that ran out is no loss").isEmpty();

            h.scheduler.advance(quick().renewRetry());

            assertThat(h.seen("SUBSCRIBE")).hasSize(3);
            assertThat(h.lost).as("granted again inside the lease, the same SID").isEmpty();
            assertThat(h.manager.live(SubHarness.KEY)).isTrue();
        }
    }

    @Test
    void aRenewalRefusedWithPreconditionFailedIsAnAnswer() {
        try (SubHarness h = new SubHarness(TestTimings.normal(), false)) {
            h.grant(SID, 1800);
            h.ensure();
            assertAnswered(h, () -> h.manager.renew(SubHarness.KEY, h.manager.generationOf(SubHarness.KEY)));
        }
    }

    @Test
    void aSubscribeRefusedWithPreconditionFailedIsAnAnswer() {
        try (SubHarness h = new SubHarness(TestTimings.normal(), false)) {
            h.health.reachable(PLAYER, h.health.mark(PLAYER));
            assertAnswered(h, h::ensure);
        }
    }

    /** A silence counted before the call is cleared by the speaker's 412, so the next one is only a first. */
    private static void assertAnswered(SubHarness h, Runnable call) {
        // Only the call itself is answered 412: what follows it says nothing health notes.
        h.speaker.once(FakeSpeaker.subscribe(SubHarness.PATH), new Answer(412, ""));
        h.speaker.always(FakeSpeaker.subscribe(SubHarness.PATH), new Answer(500, ""));
        h.health.silent(PLAYER, h.health.mark(PLAYER));
        call.run();
        h.clock.advance(PlayerHealth.SILENCE_APART);
        h.health.silent(PLAYER, h.health.mark(PLAYER));
        assertThat(h.health.status(PLAYER).online()).isTrue();
    }

    @Test
    void aNotifyOfALiveSubscriptionIsASignOfLifeAndNeverBringsThePlayerOnline() {
        try (SubHarness h = new SubHarness(TestTimings.normal(), false)) {
            h.grant(SID, 1800);
            h.ensure();
            h.health.hardFailure(PLAYER, h.health.mark(PLAYER));
            RecordedAsks asked = new RecordedAsks();
            h.health.watch(asked);
            h.manager.deliver(h.token(0), SubHarness.event("uuid:FAKE-SID-OTHER", 0));
            h.manager.deliver("not-a-token", SubHarness.event(SID, 0));
            assertThat(asked.calls).isEmpty();
            h.manager.deliver(h.token(0), SubHarness.event(SID, 0));
            assertThat(asked.calls).containsExactly("at once");
            assertThat(h.health.status(PLAYER).online()).isFalse();
        }
    }
}
