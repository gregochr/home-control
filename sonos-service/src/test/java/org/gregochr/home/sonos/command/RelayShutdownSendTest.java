package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** A send that is still under way when shutdown stops waiting for it is handed back all the same. */
class RelayShutdownSendTest {

    /** A rig that knows the station, in a room that has never played or held anything. */
    private static RelayRig knowsTheStation(int... players) {
        RelayRig relay = new RelayRig(SonosRig.of(players));
        relay.listed();
        relay.directory.judged(StationIds.of(RelayRig.id(), null), relay.directory.learn(RelayRig.id(), RelayRig.URI,
            TrackAddress.of(RelayRig.TRACK).orElseThrow()), Verdict.SUITABLE);
        relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));
        return relay;
    }

    private static CommandId play(RelayRig relay, int room) {
        return relay.rig.queues.enqueue(relay.rig.room(room), relay.spec(), "test");
    }

    /** Shutdown with no patience at all for the send under way, which then goes on. */
    private static void shutDownThen(RelayRig relay, Runnable release) throws Exception {
        relay.supervisor.giveBack(Duration.ZERO);
        release.run();
        relay.settle();
    }

    private static void assertOnItsStation(RelayRig relay) {
        assertThat(relay.loads()).last().isEqualTo("load(1,own,play)");
        assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("Not reached");
            }
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aFirstPlayStillBrowsingIsHandedBackAfterIt() throws Exception {
        try (RelayRig relay = knowsTheStation(1)) {
            CountDownLatch browsing = new CountDownLatch(1);
            CountDownLatch answered = new CountDownLatch(1);
            relay.rig.sonos.onCompoundPlay(deadlines -> {
                browsing.countDown();
                await(answered);
            });
            CommandId id = play(relay, 1);
            await(browsing);

            shutDownThen(relay, answered::countDown);

            relay.rig.await(id);
            assertOnItsStation(relay);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Step.class, names = {"SET_URI", "PLAY"})
    void aFirstPlayStillSendingIsHandedBackAfterIt(Step step) throws Exception {
        try (RelayRig relay = knowsTheStation(1)) {
            Gate held = relay.rig.sonos.hold(step, 1);
            CommandId id = play(relay, 1);
            held.awaitEntered();

            shutDownThen(relay, held::release);

            relay.rig.await(id);
            assertOnItsStation(relay);
        }
    }

    @Test
    void aPlayLedByAnotherRoomThanTheOneCommandedIsHandedBackAfterIt() throws Exception {
        try (RelayRig relay = knowsTheStation(1, 2)) {
            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            Gate held = relay.rig.sonos.hold(Step.PLAY, 1);
            CommandId id = play(relay, 2);
            held.awaitEntered();

            shutDownThen(relay, held::release);

            relay.rig.await(id);
            assertOnItsStation(relay);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Step.class, names = {"SET_URI", "PLAY"})
    void aMoveStillSendingIsHandedBackAfterIt(Step step) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            Gate held = relay.rig.sonos.hold(step, 1);
            relay.supervisor.tick();
            held.awaitEntered();

            shutDownThen(relay, held::release);

            assertOnItsStation(relay);
        }
    }

    @Test
    void aMoveStillBrowsingHasNotSentAndIsDropped() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            Gate held = relay.rig.sonos.hold(Step.BROWSE, 1);
            relay.supervisor.tick();
            held.awaitEntered();

            shutDownThen(relay, held::release);

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }
}
