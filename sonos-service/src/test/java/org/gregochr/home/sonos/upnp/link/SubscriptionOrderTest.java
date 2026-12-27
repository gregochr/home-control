package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A SUBSCRIBE or a renewal that cannot connect counts for nothing if the speaker answered after it started, or a
 * sign of life voids it. The player then stays online, so nothing would subscribe it again but a retry.
 */
class SubscriptionOrderTest {

    private static final PlayerId PLAYER = SubHarness.PLAYER;
    private static final String SID = "uuid:FAKE-SID-1";

    /** What arrives from the speaker while the call that then fails is under way. */
    private enum Since {
        ANSWER, SIGN_OF_LIFE
    }

    @ParameterizedTest
    @EnumSource(Since.class)
    void aSubscribeThatCannotConnectButIsOutdatedLeavesThePlayerOnlineAndIsTriedAgain(Since since) {
        assertIgnoredAndRetried(false, since);
    }

    @ParameterizedTest
    @EnumSource(Since.class)
    void aRenewalThatCannotConnectButIsOutdatedLeavesThePlayerOnlineAndIsSubscribedAgain(Since since) {
        assertIgnoredAndRetried(true, since);
    }

    private static void assertIgnoredAndRetried(boolean renewal, Since since) {
        ManualClock clock = new ManualClock();
        AtomicBoolean arrives = new AtomicBoolean();
        PlayerHealth[] health = new PlayerHealth[1];
        // The mark reads the ticker after it has read the counts: what arrives here is after the call's start.
        LongSupplier ticker = () -> {
            if (arrives.compareAndSet(true, false)) {
                if (since == Since.ANSWER) {
                    health[0].answered(PLAYER, health[0].mark(PLAYER));
                } else {
                    health[0].signOfLife(PLAYER);
                }
            }
            return clock.ticker().getAsLong();
        };
        health[0] = new PlayerHealth(player -> { }, ticker);
        health[0].track(PLAYER);
        health[0].reachable(PLAYER, health[0].mark(PLAYER));
        ManualScheduler scheduler = new ManualScheduler(clock);
        try (FakeSpeaker speaker = FakeSpeaker.start();
             GenaClient gena = new GenaClient(TestPatience.SOCKET, 1_000_000)) {
            SubscriptionManager manager = new SubscriptionManager(gena, new LinkClocks(clock, clock.ticker()),
                scheduler, Runnable::run, TestTimings.normal(), health[0], owner());
            if (renewal) {
                speaker.always(FakeSpeaker.subscribe(SubHarness.PATH), SubHarness.granted(SID, 1800));
                manager.ensure(SubHarness.KEY, speaker.address(), 1);
            }
            speaker.always(FakeSpeaker.subscribe(SubHarness.PATH), new FakeSpeaker.Reset());
            arrives.set(true);
            if (renewal) {
                manager.renew(SubHarness.KEY, manager.generationOf(SubHarness.KEY));
            } else {
                manager.ensure(SubHarness.KEY, speaker.address(), 1);
            }
            assertThat(arrives).isFalse();
            assertThat(health[0].status(PLAYER).online()).isTrue();
            speaker.always(FakeSpeaker.subscribe(SubHarness.PATH), SubHarness.granted(SID, 1800));
            long before = newSubscribes(speaker);

            scheduler.advance(TestTimings.normal().subscribeBackoffMin());

            assertThat(newSubscribes(speaker)).isEqualTo(before + 1);
        }
    }

    /** The SUBSCRIBEs that ask for a new subscription (a renewal carries the SID it renews). */
    private static long newSubscribes(FakeSpeaker speaker) {
        return speaker.requests().stream()
            .filter(request -> "SUBSCRIBE".equals(request.method()) && !request.headers().containsKey("sid"))
            .count();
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
