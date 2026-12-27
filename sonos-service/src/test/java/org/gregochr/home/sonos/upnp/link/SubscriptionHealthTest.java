package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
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

    /** What health asked of the checks. */
    private static final class Asked implements PlayerHealth.Watcher {
        private final List<String> calls = new CopyOnWriteArrayList<>();

        @Override
        public void ask(PlayerId player) {
            calls.add("ask");
        }

        @Override
        public void askAtOnce(PlayerId player) {
            calls.add("at once");
        }

        @Override
        public void turned(PlayerId player) {
            calls.add("turned");
        }

        @Override
        public void forgotten(PlayerId player) {
            calls.add("forgotten");
        }
    }

    private static LinkTimings quick() {
        return TestTimings.of(LIMIT, Duration.ofSeconds(2), Duration.ofMinutes(5), Duration.ofMinutes(5));
    }

    @Test
    void twoSubscribesStalledTogetherAskForOneCheckAndCountOnce() {
        try (SubHarness h = new SubHarness(quick(), true)) {
            h.health.reachable(PLAYER);
            AtomicInteger checks = new AtomicInteger();
            SpeakerChecks<String> speakerChecks = new SpeakerChecks<>(h.clock.ticker(), h.scheduler, Runnable::run,
                h.health::tracks, player -> {
                    checks.incrementAndGet();
                    // The speaker does not answer the check either.
                    h.health.silent(player, h.health.mark(player));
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
            Asked asked = new Asked();
            h.health.watch(asked);
            h.manager.renew(SubHarness.KEY, h.manager.generationOf(SubHarness.KEY));
            assertThat(asked.calls).containsExactly("ask");
            assertThat(h.health.status(PLAYER).online()).isTrue();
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
            h.health.reachable(PLAYER);
            assertAnswered(h, h::ensure);
        }
    }

    /** A silence counted before the call is cleared by the speaker's 412, so the next one is only a first. */
    private static void assertAnswered(SubHarness h, Runnable call) {
        h.speaker.always(FakeSpeaker.subscribe(SubHarness.PATH), new Answer(412, ""));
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
            h.health.hardFailure(PLAYER);
            Asked asked = new Asked();
            h.health.watch(asked);
            h.manager.deliver(h.token(0), SubHarness.event("uuid:FAKE-SID-OTHER", 0));
            h.manager.deliver("not-a-token", SubHarness.event(SID, 0));
            assertThat(asked.calls).isEmpty();
            h.manager.deliver(h.token(0), SubHarness.event(SID, 0));
            assertThat(asked.calls).containsExactly("at once");
            assertThat(h.health.status(PLAYER).online()).isFalse();
        }
    }

    /** The speaker refuses the connection, but has answered something else since the call started. */
    @Test
    void aSubscribeThatCannotConnectButStartedBeforeTheLastAnswerLeavesThePlayerOnline() {
        assertLateRefusalIgnored(false);
    }

    @Test
    void aRenewalThatCannotConnectButStartedBeforeTheLastAnswerLeavesThePlayerOnline() {
        assertLateRefusalIgnored(true);
    }

    private static void assertLateRefusalIgnored(boolean renewal) {
        ManualClock clock = new ManualClock();
        AtomicBoolean answerNext = new AtomicBoolean();
        PlayerHealth[] health = new PlayerHealth[1];
        // The mark reads the ticker after it has read the answers: an answer arriving here is after the call's start.
        LongSupplier ticker = () -> {
            if (answerNext.compareAndSet(true, false)) {
                health[0].answered(PLAYER);
            }
            return clock.ticker().getAsLong();
        };
        health[0] = new PlayerHealth(player -> { }, ticker);
        health[0].track(PLAYER);
        health[0].reachable(PLAYER);
        ManualScheduler scheduler = new ManualScheduler(clock);
        try (FakeSpeaker speaker = FakeSpeaker.start();
             GenaClient gena = new GenaClient(TestPatience.SOCKET, 1_000_000)) {
            speaker.always(FakeSpeaker.subscribe(SubHarness.PATH), SubHarness.granted(SID, 1800));
            SubscriptionManager manager = new SubscriptionManager(gena, new LinkClocks(clock, clock.ticker()),
                scheduler, Runnable::run, TestTimings.normal(), health[0], owner());
            InetSocketAddress address = speaker.address();
            if (renewal) {
                manager.ensure(SubHarness.KEY, address, 1);
            }
            speaker.close();
            answerNext.set(true);
            if (renewal) {
                manager.renew(SubHarness.KEY, manager.generationOf(SubHarness.KEY));
            } else {
                manager.ensure(SubHarness.KEY, address, 1);
            }
            assertThat(answerNext).isFalse();
            assertThat(health[0].status(PLAYER).online()).isTrue();
        }
    }

    private static SubscriptionManager.Owner owner() {
        return new SubscriptionManager.Owner() {
            @Override
            public Optional<String> callbackBase() {
                return Optional.of(SubHarness.BASE);
            }

            @Override
            public Lane.Sink sinkFor(LinkKey key) {
                return new SubHarness.Sink();
            }

            @Override
            public void fullRead(LinkKey key) {
                // Not of interest.
            }

            @Override
            public void silenceChanged() {
                // Not of interest.
            }
        };
    }
}
