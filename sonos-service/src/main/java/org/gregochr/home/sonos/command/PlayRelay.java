package org.gregochr.home.sonos.command;

import java.util.function.Supplier;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RoomStates;

/** What one play asks of the relay and marks in the state. */
final class PlayRelay {

    private final RelayHook relay;
    private final SonosTransport transport;
    private final RoomStates states;

    PlayRelay(RelayHook relay, SonosTransport transport, RoomStates states) {
        this.relay = relay;
        this.transport = transport;
        this.states = states;
    }

    /** Opens the favourite's station if it can be relayed, which waits: call it before any lock is taken. */
    CoordinatorHold.PlayMark open(Run run, PlaySpec spec) {
        RelayHook.Offer offer = offer(run, spec);
        return new CoordinatorHold.PlayMark() {
            @Override
            public RelaySource relay() {
                return offer == null ? null : offer.source();
            }

            @Override
            public <T> T gated(PlayerId coordinator, Supplier<T> relayed, Supplier<T> direct) {
                // Only a favourite is offered the relay.
                RelayKey key = RelayKey.of(((FavouriteSpec) spec).favouriteId(), offer.source().favouriteUri());
                return relay.send(coordinator, key, relayed, direct);
            }

            @Override
            public void played(PlayerId coordinator, PlaySpec played, FavouritePlay result) {
                switch (played) {
                    case FavouriteSpec favourite -> {
                        states.playedFavourite(coordinator, favourite.alias(), result.uri());
                        if (result.relayed()) {
                            states.relayHolds(favourite.favouriteId(), result.relayedFrom().uri());
                        }
                    }
                    case StreamSpec stream ->
                        states.playedStream(coordinator, stream.stream().title(), result.uri());
                }
                relay.played(coordinator, played, result, offer);
            }
        };
    }

    private RelayHook.Offer offer(Run run, PlaySpec spec) {
        if (!(spec instanceof FavouriteSpec favourite)) {
            return null;
        }
        PlayerId player = run.room().player();
        PlayerId coordinator = transport.topology().flatMap(topology -> topology.coordinatorOf(player))
            .orElse(player);
        return relay.offer(favourite.favouriteId(), coordinator).orElse(null);
    }
}
