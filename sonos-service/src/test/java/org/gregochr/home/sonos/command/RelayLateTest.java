package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What changes late: just before a send, or a household whose favourites turn out to be none. */
class RelayLateTest {

    private static final PlayerId ONE = FakeIds.player(1);

    @ParameterizedTest
    @ValueSource(strings = {"commanded", "regrouped"})
    void whatHappensWhileTheRelayTakesNoteOfTheRoomStopsTheSend(String what) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.playsDirectly(1);
            relay.rig.sonos.clearCalls();
            Runnable meanwhile = () -> {
                if ("commanded".equals(what)) {
                    relay.commands.transport("room_1", TransportSpec.Action.PLAY, "test");
                } else {
                    relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
                }
            };
            RelayGate gate = new RelayGate() {
                @Override
                public <T> T send(PlayerId coordinator, RelayKey key, Supplier<T> open, Supplier<T> closed) {
                    return open.get();
                }

                @Override
                public boolean closed() {
                    return false;
                }

                @Override
                public void took(String favouriteId, String alias, Favourite favourite) {
                    meanwhile.run();
                }
            };
            AtomicReference<ReloadSpec.Result> result = new AtomicReference<>();
            ReloadSpec spec = new ReloadSpec(ONE,
                new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, null),
                ReloadSpec.Move.toRelay(relay.relayUri(), Set.of(TransportState.PLAYING)),
                relay.counts.unchanged(ONE), relay.rig.relayHook.windows, gate, result::set);

            new QueuedReloads(relay.rig.queues).enqueue(relay.rig.room(1), spec);
            relay.settle();

            assertThat(result.get()).isEqualTo(ReloadSpec.Result.SKIPPED);
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aLeftOverRoomIsClearedWhenTheHouseholdHasNoFavouritesAtAll() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.rig.states.favouritesLoaded(List.of());
            RelayEdgeTest.leftOver(relay, RelayRig.id());
            relay.rig.sonos.favouritesAre(new CallResult.Ok<>(List.of()));

            relay.tick();

            assertThat(relay.rig.sonos.calls()).contains("clear(1)");
            assertThat(relay.rig.sonos.mediaNow(1)).isEmpty();
        }
    }
}
