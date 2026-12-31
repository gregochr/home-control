package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Whom the link asks to read a source again, and when (ADR-0045). */
class SourceRowsAskWhomTest {

    private LinkRig rig;

    @BeforeEach
    void start() {
        rig = new LinkRig(1, 2);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    /** A link whose two players have both answered, so that one of them is the anchor. */
    private LinkCore core(ManualClock clock, ManualScheduler waits) {
        LinkSettings settings = new LinkSettings("", Optional.empty(), target -> Optional.empty(),
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
            TestPatience.SOCKET, Optional.empty());
        LinkCore core = new LinkCore(settings, new LinkClocks(clock, clock.ticker()), waits, Runnable::run,
            SpeakerEndpointPolicy.production(), () -> null, () -> null);
        for (int number = 1; number <= 2; number++) {
            core.health.track(rig.player(number));
            core.health.reachable(rig.player(number), core.health.mark(rig.player(number)));
        }
        return core;
    }

    /** The speaker the link takes for its anchor, and the other one. */
    private int[] anchorAndOther() {
        boolean oneFirst = rig.player(1).hashed().compareTo(rig.player(2).hashed()) < 0;
        return oneFirst ? new int[] {1, 2} : new int[] {2, 1};
    }

    private long calls(int number, String action) {
        return rig.speaker(number).requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#" + action))
            .count();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFormerAnchorsLossCountedAfterTheNewOneWasGrantedAsksTheNewOneThroughTheLink(boolean foundByARead) {
        ManualClock clock = new ManualClock();
        LinkCore core = core(clock, new ManualScheduler(clock));
        core.cache.offer(rig.cache.current().orElseThrow());
        int[] speakers = anchorAndOther();
        LinkKey old = new LinkKey(rig.player(speakers[1]), EventService.ZONE_GROUP_TOPOLOGY);
        // the anchor's subscription is granted between the loss being judged and its successor being asked
        AtomicBoolean granted = new AtomicBoolean();
        core.sources.liveness(key -> granted.getAndSet(true));
        long before = calls(speakers[0], "GetZoneGroupState");

        if (foundByARead) {
            core.sources.lostIfHeard(old);
        } else {
            core.sources.lost(old);
        }

        assertThat(calls(speakers[0], "GetZoneGroupState")).isGreaterThan(before);
    }

    /** A link that counts how often the favourites are asked for again. */
    private LinkCore counting(ManualClock clock, ManualScheduler waits, AtomicInteger asked) {
        LinkCore core = core(clock, waits);
        core.hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void favouritesChanged() {
                asked.incrementAndGet();
            }
        });
        core.cache.offer(rig.cache.current().orElseThrow());
        return core;
    }

    @Test
    void anAnsweredFavouritesReadStartsTheNextFailureFromTheShortestWait() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        AtomicInteger asked = new AtomicInteger();
        LinkCore core = counting(clock, waits, asked);
        core.favouritesRead(false);
        waits.advance(TestTimings.normal().subscribeBackoffMin());
        assertThat(asked).hasValue(1);

        core.favouritesRead(true);
        core.favouritesRead(false);
        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(asked).hasValue(2);
    }

    /** Nothing retries it: the loss is counted, so the one ask follows and no more, and the net sees it. */
    @Test
    void aFavouritesReadThatFailsWhileItsSubscriptionIsNotLiveIsCountedLostAndAskedForOnce() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        AtomicInteger asked = new AtomicInteger();
        LinkCore core = counting(clock, waits, asked);
        core.sources.liveness(key -> false);

        core.favouritesRead(false);
        waits.advance(TestTimings.normal().reconcilePeriod());

        assertThat(core.sources.favouritesLosses()).isEqualTo(1);
        assertThat(asked).hasValue(1);
    }

    @Test
    void aPlayersOwnSourceIsAskedForAgainOfThatPlayerAndNotOfTheAnchor() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = core(clock, waits);
        core.cache.offer(rig.cache.current().orElseThrow());
        int[] speakers = anchorAndOther();
        rig.speaker(speakers[1]).fail("GetTransportInfo", 500, "");
        LinkKey own = new LinkKey(rig.player(speakers[1]), EventService.AV_TRANSPORT);
        core.sources.lost(own);
        core.reads.request(own);
        long first = calls(speakers[1], "GetTransportInfo");

        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(calls(speakers[1], "GetTransportInfo")).isGreaterThan(first);
        assertThat(calls(speakers[0], "GetTransportInfo")).isZero();
    }
}
