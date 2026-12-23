package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.applied;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.command.MuteSpec.Action;
import org.gregochr.home.sonos.room.MuteValue;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** Mute commands through the real queues: staleness, the order of presses, and what settles. */
class MuteQueueTest {

    private static final Outcome.Succeeded MUTED = new Outcome.Succeeded(false, new MuteValue(true));

    @Test
    void aToggleThatWaitedLongerThanFiveSecondsIsDroppedAndTheLaterPressFlipsExactlyOnce() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());
            CommandId running = rig.commands.mute("room_1", Action.MUTE, SonosRig.CLIENT);
            parked.awaitEntered();
            CommandId first = rig.commands.mute("room_1", Action.TOGGLE, SonosRig.CLIENT);
            rig.clock.advance(Duration.ofSeconds(6));
            CommandId second = rig.commands.mute("room_1", Action.TOGGLE, SonosRig.CLIENT);
            parked.release();

            assertThat(rig.await(running).outcome()).isEqualTo(MUTED);
            assertThat(rig.await(first).outcome()).isEqualTo(new Outcome.DroppedStale());
            assertThat(applied(rig.await(second).outcome())).isEqualTo(new MuteValue(false));
            assertThat(rig.sonos.calls()).containsExactly("setMute(1,true)", "mute(1)", "setMute(1,false)");
        }
    }

    @Test
    void nPressesFlipNTimesBecauseAdjacentTogglesNeverCombine() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());
            CommandId running = rig.commands.mute("room_1", Action.UNMUTE, SonosRig.CLIENT);
            parked.awaitEntered();
            CommandId first = rig.commands.mute("room_1", Action.TOGGLE, SonosRig.CLIENT);
            CommandId second = rig.commands.mute("room_1", Action.TOGGLE, SonosRig.CLIENT);
            CommandId third = rig.commands.mute("room_1", Action.TOGGLE, SonosRig.CLIENT);
            parked.release();

            rig.await(running);
            assertThat(applied(rig.await(first).outcome())).isEqualTo(new MuteValue(true));
            assertThat(applied(rig.await(second).outcome())).isEqualTo(new MuteValue(false));
            assertThat(applied(rig.await(third).outcome())).isEqualTo(new MuteValue(true));
            assertThat(rig.sonos.mutedNow(1)).isTrue();
        }
    }

    @Test
    void aMuteStillSettlingSurvivesAGroupVolumeOnItsRoom() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            assertThat(applied(rig.runQueued(2, new MuteSpec(Action.MUTE)))).isEqualTo(new MuteValue(true));
            assertThat(rig.runQueued(2, new SetVolumeSpec(30, 60))).isEqualTo(
                new Outcome.Succeeded(false, new VolumeValue(30)));
            assertThat(rig.store.get(rig.room(2)).desired()).containsKeys("mute", "volume");

            rig.groupVolume(1, 40);

            assertThat(rig.store.get(rig.room(2)).desired().get("mute")).isEqualTo(new MuteValue(true));
            assertThat(rig.store.get(rig.room(2)).desired()).doesNotContainKey("volume");
        }
    }

    @Test
    void aMuteStillSettlingSurvivesARegroupOfItsRoom() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.runQueued(2, new MuteSpec(Action.MUTE));

            Outcome regrouped = rig.await(rig.commands.group("room_2", Bodies.json("{\"to\":\"room_1\"}"),
                SonosRig.CLIENT)).outcome();

            assertThat(regrouped).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.store.get(rig.room(2)).desired().get("mute")).isEqualTo(new MuteValue(true));
        }
    }

    @Test
    void aPlayWithAVolumeOnAMutedMemberKeepsItsSettlingMuteAndNeverTouchesMute() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.runQueued(2, new MuteSpec(Action.MUTE));
            int before = rig.sonos.calls().size();

            Outcome played = rig.runQueued(1, new FavouriteSpec("fav_a", "FV:2/1", List.of("room_2"), 30));

            assertThat(played).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls().subList(before, rig.sonos.calls().size()))
                .anyMatch(call -> call.startsWith("setVolume(2")).noneMatch(call -> call.startsWith("setMute("));
            assertThat(rig.store.get(rig.room(2)).desired().get("mute")).isEqualTo(new MuteValue(true));
            assertThat(rig.store.get(rig.room(2)).desired()).doesNotContainKey("volume");
        }
    }

    @Test
    void aReportedMuteSettlesTheDesiredMuteAndTheStateShowsItOnce() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.runQueued(1, new MuteSpec(Action.MUTE));
            assertThat(rig.store.get(rig.room(1)).desired()).containsKey("mute");

            rig.sonos.report(1, Bodies.muted(true));

            assertThat(rig.store.get(rig.room(1)).desired()).isNull();
        }
    }

    @Test
    void aMuteThatTheSpeakerNeverReportsIsGivenUpAfterTheSettlingWindow() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.runQueued(1, new MuteSpec(Action.MUTE));
            assertThat(rig.store.get(rig.room(1)).desired()).containsKey("mute");
            // The outcome can be had before the settling timer is set; the state published after it cannot.
            Eventually.await("the state after the command to be published",
                () -> rig.store.get(rig.room(1)).pendingCommandId() == null);

            rig.scheduler.advance(Duration.ofSeconds(4));

            // Due now, but put off to a thread of its own if the worker still holds the queue's lock.
            Eventually.await("the settling mute to be given up",
                () -> rig.store.get(rig.room(1)).desired() == null);
        }
    }
}
