package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Without events a read of the grouping or the favourites that fails is asked again, whoever is the anchor by the time
 * it has failed; with them the new anchor's subscription vouches for the grouping (ADR-0045).
 */
class HouseholdReadFailedTest {

    private final LinkRig rig = new LinkRig(1, 2);
    private final ManualClock clock = new ManualClock();
    private final ManualScheduler waits = new ManualScheduler(clock);
    private final LinkCore core = new LinkCore(new LinkSettings("", Optional.empty(), target -> Optional.empty(),
        new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
        TestPatience.SOCKET, Optional.empty()), new LinkClocks(clock, clock.ticker()), waits, Runnable::run,
        address -> true, () -> null, () -> null);
    /** The anchor is the speaker whose hashed id sorts first. */
    private final int anchor = rig.player(1).hashed().compareTo(rig.player(2).hashed()) < 0 ? 1 : 2;
    private final int other = 3 - anchor;

    @AfterEach
    void stop() {
        rig.close();
    }

    private void reachable(int number) {
        core.health.track(rig.player(number));
        core.health.reachable(rig.player(number), core.health.mark(rig.player(number)));
    }

    private LinkKey zones(int number) {
        return new LinkKey(rig.player(number), EventService.ZONE_GROUP_TOPOLOGY);
    }

    private void answersTheGrouping(int number) {
        rig.speaker(number).always("GetZoneGroupState", new Answer(200, ZoneXml.answer(Map.of(
            1, rig.speaker(1).address().getPort(), 2, rig.speaker(2).address().getPort()), 1, 2), Map.of()));
    }

    private void theUsualWaitPasses() {
        waits.advance(TestTimings.normal().subscribeBackoffMin());
    }

    @Test
    void theReadOfAnAnchorJustGoneIsALossAndTheAnchorOfTheTimeIsAskedAfterTheUsualWait() {
        core.cache.offer(rig.cache.current().orElseThrow());
        reachable(anchor);
        rig.speaker(other).always("GetZoneGroupState", new Answer(500, "", Map.of()));
        answersTheGrouping(anchor);

        core.reads.request(zones(other));

        assertThat(core.sources.unheard(zones(other))).isTrue();
        int before = rig.count("GetZoneGroupState");
        theUsualWaitPasses();
        assertThat(rig.count("GetZoneGroupState")).isEqualTo(before + 1);
        assertThat(core.sources.unheard(zones(other))).isFalse();
    }

    /** The other player leaves the topology: from here nothing knows its address. */
    private void theOtherLeaves() {
        // the rig's own read was numbered first, so this one is numbered after it
        core.cache.startRead();
        assertThat(core.cache.offer(Topologies.of(core.cache.startRead(),
            Map.of(anchor, rig.speaker(anchor).address().getPort()), anchor))).isTrue();
    }

    @Test
    void aReadThatCannotBeMadeBecauseItsPlayerHasLeftIsNoLossAndTheAnchorIsAskedInstead() {
        core.cache.offer(rig.cache.current().orElseThrow());
        reachable(anchor);
        answersTheGrouping(anchor);
        theOtherLeaves();

        core.reads.request(zones(other));

        assertThat(rig.speaker(other).requests()).isEmpty();
        assertThat(core.sources.unheard(zones(other))).isFalse();
        assertThat(rig.speaker(anchor).requests()).hasSize(1);
    }

    @Test
    void withNoAnchorToAskInItsPlaceASourceAlreadyLostIsStillAskedForAfterTheUsualWait() {
        core.cache.offer(rig.cache.current().orElseThrow());
        reachable(anchor);
        answersTheGrouping(anchor);
        theOtherLeaves();
        core.sources.anchor(Optional::empty);
        core.sources.lost(zones(other));

        core.reads.request(zones(other));

        assertThat(rig.speaker(anchor).requests()).isEmpty();
        theUsualWaitPasses();
        assertThat(rig.speaker(anchor).requests()).hasSize(1);
    }

    @Test
    void aReadThatWasMadeAndFailedIsALossAlsoWhenItsPlayerHasLeftMeanwhile() throws InterruptedException {
        core.cache.offer(rig.cache.current().orElseThrow());
        reachable(anchor);
        answersTheGrouping(anchor);
        CountDownLatch gate = rig.speaker(other).gate();
        rig.speaker(other).always("GetZoneGroupState", new Held(gate, new Answer(500, "", Map.of())));
        Thread read = Thread.ofPlatform().start(() -> core.reads.request(zones(other)));
        rig.speaker(other).awaitRequest();
        theOtherLeaves();

        gate.countDown();

        assertThat(read.join(TestPatience.NETWORK)).isTrue();
        assertThat(core.sources.unheard(zones(other))).isTrue();
        assertThat(rig.speaker(anchor).requests()).isEmpty();
        theUsualWaitPasses();
        assertThat(rig.speaker(anchor).requests()).hasSize(1);
        assertThat(core.sources.unheard(zones(other))).isFalse();
    }

    @Test
    void aRefusedConnectionThatMovesTheAnchorBeforeTheFailureIsCountedIsALossAllTheSame() {
        core.cache.offer(rig.cache.current().orElseThrow());
        reachable(anchor);
        reachable(other);
        answersTheGrouping(other);
        rig.speaker(anchor).close();

        core.reads.request(zones(anchor));

        assertThat(core.health.usable(rig.player(anchor))).as("the anchor has moved").isFalse();
        assertThat(core.sources.unheard(zones(anchor))).isTrue();
        int before = rig.speaker(other).requests().size();
        theUsualWaitPasses();
        assertThat(rig.speaker(other).requests()).hasSize(before + 1);
        assertThat(core.sources.unheard(zones(anchor))).isFalse();
    }

    @Test
    void withEventingOnTheNewAnchorsSubscriptionVouchesForTheGrouping() {
        core.cache.offer(rig.cache.current().orElseThrow());
        reachable(anchor);
        core.sources.liveness(key -> true);
        rig.speaker(other).always("GetZoneGroupState", new Answer(500, "", Map.of()));

        core.reads.request(zones(other));
        theUsualWaitPasses();

        assertThat(core.sources.unheard(zones(other))).isFalse();
        assertThat(rig.speaker(anchor).requests()).isEmpty();
    }

    @Test
    void favouritesNotReadFromAnAnchorThatWentWhileRefusingAreAskedOfTheAnchorOfTheTime() {
        core.cache.offer(rig.cache.current().orElseThrow());
        reachable(anchor);
        reachable(other);
        AtomicInteger asked = new AtomicInteger();
        core.hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void favouritesChanged() {
                asked.incrementAndGet();
            }
        });
        answersTheGrouping(other);
        rig.speaker(anchor).close();

        core.transport.favourites(Deadline.after(clock.ticker(), TestPatience.SOCKET));
        core.favouritesRead(false);

        assertThat(core.health.usable(rig.player(anchor))).as("the anchor has moved").isFalse();
        assertThat(asked).hasValue(0);
        theUsualWaitPasses();
        assertThat(asked).hasValue(1);
    }

    @Test
    void aListNotReadAfterOneThatWasIsAskedForAfterTheUsualWaitThoughALongerAskStillWaits() {
        core.cache.offer(rig.cache.current().orElseThrow());
        reachable(anchor);
        AtomicInteger asked = new AtomicInteger();
        core.hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void favouritesChanged() {
                asked.incrementAndGet();
            }
        });
        core.favouritesRead(false);
        theUsualWaitPasses();
        // the second failure running waits longer; then the list is read, and after that not read again
        core.favouritesRead(false);
        core.favouritesRead(true);
        core.favouritesRead(false);

        theUsualWaitPasses();

        assertThat(asked).hasValue(2);
        theUsualWaitPasses();
        assertThat(asked).as("the longer wait it replaced asks nothing").hasValue(2);
    }
}
