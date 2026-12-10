package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.command.VolumeStepSpec.Direction;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/**
 * What the volume commands leave in the ledger and in settling, through the ledger their context carries: a command
 * accepted earlier finds that the group volume wrote the room, and a room that a command wrote has its settling given
 * up.
 */
class LedgerUseTest {

    @Test
    void theLedgerTheQueuesHandOutIsTheQueuesOwn() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CommandId older = rig.queues.enqueue(rig.room(1), new TransportSpec(Action.PAUSE), SonosRig.CLIENT);
            CommandId newer = rig.queues.enqueue(rig.room(1), new TransportSpec(Action.PLAY), SonosRig.CLIENT);
            rig.await(newer);

            rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, newer);

            assertThat(rig.queues.newerApplied(rig.room(2), SonosKinds.VOLUME, older)).isTrue();
            assertThat(rig.queues.ledger().newerApplied(rig.room(2), SonosKinds.VOLUME, older)).isTrue();
        }
    }

    @Test
    void aGroupVolumeNotesEachRoomItWroteAndGivesUpTheirSettling() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            assertThat(rig.runQueued(2, new SetVolumeSpec(10, 60))).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.store.get(rig.room(2)).desired()).as("the set-volume is settling").isNotNull();
            CommandId older = rig.queues.enqueue(rig.room(1), new TransportSpec(Action.PAUSE), SonosRig.CLIENT);
            rig.await(older);
            assertThat(rig.queues.newerApplied(rig.room(1), SonosKinds.VOLUME, older)).isFalse();
            assertThat(rig.queues.newerApplied(rig.room(2), SonosKinds.VOLUME, older)).isFalse();

            assertThat(rig.groupVolume(1, 40)).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(rig.queues.newerApplied(rig.room(1), SonosKinds.VOLUME, older)).isTrue();
            assertThat(rig.queues.newerApplied(rig.room(2), SonosKinds.VOLUME, older)).isTrue();
            assertThat(rig.store.get(rig.room(2)).desired()).isNull();
            assertThat(rig.store.get(rig.room(1)).desired()).isNull();
        }
    }

    @Test
    void aVolumeStepNotesTheRoomItWrote() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CommandId older = rig.queues.enqueue(rig.room(2), new TransportSpec(Action.PAUSE), SonosRig.CLIENT);
            rig.await(older);
            assertThat(rig.queues.newerApplied(rig.room(2), SonosKinds.VOLUME, older)).isFalse();

            CommandId step = rig.commands.volumeStep("room_2", Direction.UP, SonosRig.CLIENT);

            assertThat(rig.await(step).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.queues.newerApplied(rig.room(2), SonosKinds.VOLUME, older)).isTrue();
        }
    }

    @Test
    void aPlayThatWroteAVolumeGivesUpTheSettlingOfTheRoomsItWrote() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3)) {
            rig.runQueued(2, new SetVolumeSpec(10, 60));
            assertThat(rig.store.get(rig.room(2)).desired()).as("the set-volume is settling").isNotNull();

            Outcome outcome = rig.runQueued(1, new FavouriteSpec("fav_a", "FV:2/1", null, 30));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(30);
            assertThat(rig.store.get(rig.room(2)).desired()).isNull();
        }
    }
}
