package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A read of a source that failed while a change would be heard is made again (ADR-0045). */
class SourceRowsAskAgainTest {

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

    @Test
    void aFavouritesListNotReadWhileItsSubscriptionIsLiveIsAskedForAgain() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = core(clock, waits);
        RecordingReports reports = new RecordingReports();
        RoomStates states = new RoomStates(new FakeSonos(), reports, TestSettings.defaults(), StateLock.plain());
        Favourite radio = new Favourite("FV:2/1", "Invented Radio", FavouriteType.INSTANT_PLAY, "x-fake:one", "",
            "", "", null);
        Deque<CallResult<List<Favourite>>> answers = new ArrayDeque<>();
        answers.add(new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.BROWSE));
        answers.add(new CallResult.Ok<>(List.of(radio)));
        core.hub.add(states);
        core.hub.add(new FavouritesCache(Runnable::run, deadline -> answers.remove(), clock.ticker(),
            TestPatience.SOCKET, () -> states.favourites().reading(core::browsedUnderALiveSubscription,
                core.sources::favouritesLosses,
                core.sources::favouritesHeard, core::favouritesRead)));
        states.start();
        core.cache.offer(rig.cache.current().orElseThrow());
        assertThat(answers).as("the first read, at the first topology, failed").hasSize(1);

        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(answers).isEmpty();
        core.hub.playerReport(rig.player(1), new PlayerReport(TransportState.PLAYING, radio.uri(), SourceKind.RADIO,
            "", null, null, TrackState.CLEARED, null, null, null));
        RoomState room = (RoomState) reports.latest().get(SonosKinds.room(ResourceKey.of("room_1")));
        assertThat(room.favourite()).isEqualTo("invented_radio");
        assertThat(room.unknown().names()).doesNotContain("favourite");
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

    /** The resync after an overflow reads coordinators only: the net reads a member's transport, once. */
    @Test
    void aMembersTransportLeftLostByAnOverflowIsReadOnceAtTheTick() {
        rig.close();
        rig = new LinkRig(true, 1, 2);
        // the sources are asked in no set order: a topology read that answered would put another in this one's place
        for (int number = 1; number <= 2; number++) {
            rig.speaker(number).fail("GetZoneGroupState", 500, "");
        }
        ManualClock clock = new ManualClock();
        LinkCore core = core(clock, new ManualScheduler(clock));
        core.cache.offer(rig.cache.current().orElseThrow());
        core.lostAll();

        core.askForWhatIsLeft();
        core.askForWhatIsLeft();

        for (int number = 1; number <= 2; number++) {
            assertThat(calls(number, "GetTransportInfo")).isEqualTo(1);
            assertThat(calls(number, "GetVolume")).isEqualTo(1);
        }
    }

    /** A topology read after the link's, that no longer names the speaker. */
    private static Topology without(Topology before, PlayerId left) {
        return new Topology(before.players().stream().filter(player -> !player.id().equals(left)).toList(),
            before.groups().stream().filter(group -> !group.coordinator().equals(left)).toList(), List.of(),
            List.of(), 1000);
    }

    @Test
    void withoutEventingTheFavouritesAreStillAskedForWhenTheAnchorThatFailedHasLeft() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = core(clock, waits);
        int[] speakers = anchorAndOther();
        rig.speaker(speakers[0]).fail("Browse", 500, "");
        rig.speaker(speakers[1]).fail("Browse", 500, "");
        RoomStates states = new RoomStates(new FakeSonos(), new RecordingReports(), TestSettings.defaults(),
            StateLock.plain());
        core.hub.add(new FavouritesCache(Runnable::run, core.transport::favourites, clock.ticker(),
            TestPatience.SOCKET, () -> states.favourites().reading(core::browsedUnderALiveSubscription,
                core.sources::favouritesLosses,
                core.sources::favouritesHeard, core::favouritesRead)));
        Topology before = rig.cache.current().orElseThrow();
        core.cache.offer(before);
        assertThat(calls(speakers[0], "Browse")).isPositive();
        core.cache.offer(without(before, rig.player(speakers[0])));

        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(calls(speakers[1], "Browse")).isPositive();
    }

    @Test
    void theGroupingIsStillAskedForWhenTheSpeakerAskedHasLeft() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = core(clock, waits);
        int[] speakers = anchorAndOther();
        rig.speaker(speakers[0]).fail("GetZoneGroupState", 500, "");
        Topology before = rig.cache.current().orElseThrow();
        core.cache.offer(before);
        core.reads.request(new LinkKey(rig.player(speakers[0]), EventService.ZONE_GROUP_TOPOLOGY));
        assertThat(calls(speakers[0], "GetZoneGroupState")).isPositive();
        core.cache.offer(without(before, rig.player(speakers[0])));

        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(calls(speakers[1], "GetZoneGroupState")).isPositive();
    }

    @Test
    void aPlayerThatHasLeftTheTopologyIsForgotten() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = core(clock, waits);
        Topology before = rig.cache.current().orElseThrow();
        core.cache.offer(before);
        LinkKey gone = new LinkKey(rig.player(2), EventService.AV_TRANSPORT);
        core.sources.lost(gone);
        core.cache.offer(Topologies.of(1000, 1));
        core.reads.request(gone);
        // were a read still waiting for it, it would be made once the player is named again
        core.cache.offer(new Topology(before.players(), before.groups(), List.of(), List.of(), 2000));
        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(rig.count("GetTransportInfo")).isZero();
    }

    @Test
    void aSpeakerThatIsNotTheAnchorLosingAHouseholdSourceLosesNothing() {
        ManualClock clock = new ManualClock();
        LinkCore core = core(clock, new ManualScheduler(clock));
        core.cache.offer(rig.cache.current().orElseThrow());
        core.sources.liveness(key -> true);

        // the anchor is the speaker whose hashed id sorts first
        boolean oneFirst = rig.player(1).hashed().compareTo(rig.player(2).hashed()) < 0;
        LinkKey other = new LinkKey(rig.player(oneFirst ? 2 : 1), EventService.ZONE_GROUP_TOPOLOGY);
        core.sources.lost(other);

        assertThat(core.sources.unheard(other)).isFalse();
    }
}
