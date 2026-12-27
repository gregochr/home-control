package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.junit.jupiter.api.Test;

/** A SUBSCRIBE or a renewal that cannot connect counts for nothing if the speaker answered after it started. */
class SubscriptionOrderTest {

    private static final PlayerId PLAYER = SubHarness.PLAYER;
    private static final String SID = "uuid:FAKE-SID-1";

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
