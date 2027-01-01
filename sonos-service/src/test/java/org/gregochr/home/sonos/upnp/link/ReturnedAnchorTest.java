package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * One speaker alone, so the anchor, that goes and returns over and over inside {@link ReturnReads#SPACING}: what is the
 * household's and no one player's is read at its first return and once more at the end, whoever would have asked for it
 * in between (ADR-0045).
 */
class ReturnedAnchorTest {

    private final LinkRig rig = new LinkRig(1);
    private final SubHarness subscriptions = new SubHarness(TestTimings.normal(), false);
    private final ManualClock clock = new ManualClock();
    private final ManualScheduler waits = new ManualScheduler(clock);
    private final LinkCore core = new LinkCore(new LinkSettings("", Optional.empty(), target -> Optional.empty(),
        new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
        TestPatience.SOCKET, Optional.empty()), new LinkClocks(clock, clock.ticker()), waits, Runnable::run,
        address -> true, () -> null, () -> null);
    private final AtomicInteger favourites = new AtomicInteger();
    private final PlayerId player = rig.player(1);

    @AfterEach
    void stop() {
        subscriptions.close();
        rig.close();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void threeReturnsInTheTimeReadTheHouseholdsAtOnceAndAtTheEnd(boolean events) {
        start(events, waits);
        int groupings = rig.count("GetZoneGroupState");
        int lists = favourites.get();
        int transports = rig.count("GetTransportInfo");

        goesAndReturns();
        goesAndReturns();
        goesAndReturns();

        assertThat(rig.count("GetZoneGroupState")).as("grouping, at once").isEqualTo(groupings + 1);
        assertThat(favourites.get()).as("favourites, at once").isEqualTo(lists + 1);
        assertThat(rig.count("GetTransportInfo")).isEqualTo(transports + 1);

        waits.advance(ReturnReads.SPACING);
        core.askForWhatIsLeft();

        assertThat(rig.count("GetZoneGroupState")).as("grouping, at the end").isEqualTo(groupings + 2);
        assertThat(favourites.get()).as("favourites, at the end").isEqualTo(lists + 2);
        assertThat(rig.count("GetTransportInfo")).isEqualTo(transports + 2);
    }

    /**
     * Nothing can be put off, so nothing is on its way at the later returns: what was lost is asked for at once, the
     * household's two as the anchor comes back and the player's own at the tick.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void withATimerThatTakesNothingEverythingIsStillReadAtEachReturn(boolean events) {
        start(events, new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                throw new RejectedExecutionException("no timer");
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                throw new RejectedExecutionException("no timer");
            }
        });
        int groupings = rig.count("GetZoneGroupState");
        int lists = favourites.get();
        int transports = rig.count("GetTransportInfo");

        goesAndReturns();
        goesAndReturns();
        goesAndReturns();

        assertThat(rig.count("GetZoneGroupState")).isEqualTo(groupings + 3);
        assertThat(favourites.get()).isEqualTo(lists + 3);
        assertThat(rig.count("GetTransportInfo")).as("its own, by the tick").isEqualTo(transports + 3);
    }

    /** The link over one speaker that has been read, long enough ago for the next return to be read at once. */
    private void start(boolean events, Scheduler returns) {
        OneSpeaker.answers(rig.speaker(1));
        if (events) {
            core.sources.liveness(key -> true);
        }
        core.hub.add(LinkReactions.over(core, subscriptions.manager, appeared -> { }, clock.ticker(), returns,
            Runnable::run));
        core.hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void favouritesChanged() {
                // as the favourites' reader does: the list is browsed, and heard
                favourites.incrementAndGet();
                core.sources.favouritesHeard(core.sources.favouritesLosses());
            }
        });
        core.cache.offer(Topologies.of(1, java.util.Map.of(1, rig.speaker(1).address().getPort()), 1));
        core.health.reachable(player, core.health.mark(player));
        waits.advance(ReturnReads.SPACING);
    }

    /** Goes, returns a moment later, and then the link's tick comes round. */
    private void goesAndReturns() {
        clock.advance(Duration.ofSeconds(1));
        core.health.hardFailure(player, core.health.mark(player));
        core.askForWhatIsLeft();
        clock.advance(Duration.ofSeconds(1));
        core.health.reachable(player, core.health.mark(player));
        core.askForWhatIsLeft();
    }
}
