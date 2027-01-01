package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.Eventually;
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
        AtomicInteger silences = new AtomicInteger();
        try (FakeSpeaker speaker = FakeSpeaker.start();
             GenaClient gena = new GenaClient(TestPatience.SOCKET, 1_000_000)) {
            SubscriptionManager manager = new SubscriptionManager(gena, new LinkClocks(clock, clock.ticker()),
                scheduler, Runnable::run, TestTimings.normal(), health[0], owner(silences));
            InetSocketAddress address = speaker.address();
            if (renewal) {
                speaker.always(FakeSpeaker.subscribe(SubHarness.PATH), SubHarness.granted(SID, 1800));
                manager.ensure(SubHarness.KEY, address, 1);
            }
            speaker.close();
            arrives.set(true);
            if (renewal) {
                manager.renew(SubHarness.KEY, manager.generationOf(SubHarness.KEY));
            } else {
                manager.ensure(SubHarness.KEY, address, 1);
            }
            assertThat(arrives).isFalse();
            assertThat(health[0].status(PLAYER).online()).isTrue();
            // The key is silent until the retry is answered, and its owner is told.
            assertThat(silences).hasValue(1);

            // The retry is a new SUBSCRIBE: nothing outdates its failure to connect, so it counts.
            scheduler.advance(TestTimings.normal().subscribeBackoffMin());

            assertThat(health[0].status(PLAYER).online()).isFalse();
        }
    }

    /** What happens to the entry while health is asking for a check, before the retry would be set. */
    private enum Moved {
        DROPPED, BEGUN_AGAIN, CLOSED
    }

    @ParameterizedTest
    @EnumSource(Moved.class)
    void anEntryThatHasMovedOnIsNeitherMarkedSilentNorRetried(Moved moved) throws InterruptedException {
        ManualClock clock = new ManualClock();
        AtomicBoolean arrives = new AtomicBoolean();
        PlayerHealth[] health = new PlayerHealth[1];
        health[0] = new PlayerHealth(player -> { }, () -> {
            if (arrives.compareAndSet(true, false)) {
                health[0].answered(PLAYER, health[0].mark(PLAYER));
            }
            return clock.ticker().getAsLong();
        });
        health[0].track(PLAYER);
        health[0].reachable(PLAYER, health[0].mark(PLAYER));
        ManualScheduler scheduler = new ManualScheduler(clock);
        AtomicInteger silences = new AtomicInteger();
        try (FakeSpeaker speaker = FakeSpeaker.start();
             GenaClient gena = new GenaClient(TestPatience.SOCKET, 1_000_000)) {
            SubscriptionManager manager = new SubscriptionManager(gena, new LinkClocks(clock, clock.ticker()),
                scheduler, Runnable::run, TestTimings.normal(), health[0], owner(silences));
            InetSocketAddress address = speaker.address();
            speaker.close();
            // On a thread of its own: it waits for the call that is under way, which is the one asking.
            Thread closing = Thread.ofVirtual().unstarted(manager::closeAndUnsubscribe);
            RecordedAsks asked = new RecordedAsks();
            asked.whenAsked = () -> {
                health[0].watch(HealthWatcher.NONE);
                switch (moved) {
                    case DROPPED -> manager.sync(Map.of(), Set.of());
                    // Begun again under a new generation, which fails in its turn and is left without a retry.
                    case BEGUN_AGAIN -> manager.ensure(SubHarness.KEY, address, 2);
                    case CLOSED -> {
                        closing.start();
                        Eventually.await("the manager to close", manager::closed);
                    }
                }
            };
            health[0].watch(asked);
            arrives.set(true);
            manager.ensure(SubHarness.KEY, address, 1);
            if (moved == Moved.CLOSED) {
                assertThat(closing.join(TestPatience.NETWORK)).isTrue();
            }
            assertThat(scheduler.pendingTasks()).isZero();
            assertThat(silences).hasValue(0);
        }
    }

    private static SubscriptionOwner owner(AtomicInteger silences) {
        return new SubscriptionOwner() {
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
            public long lost(LinkKey key) {
                return Sources.NOT_COUNTED;
            }

            @Override
            public void silenceChanged() {
                silences.incrementAndGet();
            }
        };
    }
}
