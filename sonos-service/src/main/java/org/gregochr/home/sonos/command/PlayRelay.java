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
        if (offer != null) {
            note(coordinator(run), (FavouriteSpec) spec, offer.source().favouriteUri());
        }
        noteSent(spec);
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
                    case FavouriteSpec favourite ->
                        states.playedFavourite(coordinator, favourite.alias(), result.uri());
                    case StreamSpec stream ->
                        states.playedStream(coordinator, stream.stream().title(), result.uri());
                    case ItemSpec _ -> {
                        // State reads the item from the speaker's address; the relay below still lets go of the room.
                    }
                }
                relay.played(coordinator, played, result, offer);
            }
        };
    }

    /**
     * What the play is to send, noted before any lock is taken: nothing then takes one between the last check of the
     * group and the send. A favourite's address is its own as the list held has it.
     */
    private void noteSent(PlaySpec spec) {
        switch (spec) {
            case FavouriteSpec favourite -> states.favourites().uriOf(favourite.favouriteId())
                .ifPresent(uri -> states.sending(uri, null, favourite.alias()));
            case StreamSpec stream -> states.sending(stream.stream().uri(), stream.stream().title(), null);
            case ItemSpec item -> states.sending(item.uri(), null, null);
        }
    }

    private RelayHook.Offer offer(Run run, PlaySpec spec) {
        if (!(spec instanceof FavouriteSpec favourite)) {
            return null;
        }
        return relay.offer(favourite.favouriteId(), coordinator(run)).orElse(null);
    }

    private PlayerId coordinator(Run run) {
        PlayerId player = run.room().player();
        return transport.topology().flatMap(topology -> topology.coordinatorOf(player)).orElse(player);
    }

    /**
     * The hand-back copy and the state's note of the address, in the gate and before anything is sent: a call that
     * times out may still set the address. As in a reload, they come before the play's final checks (they may block),
     * and are not taken back if nothing is sent (docs/STEP-11.md 3.5).
     */
    private void note(PlayerId coordinator, FavouriteSpec favourite, String uri) {
        String id = favourite.favouriteId();
        relay.send(coordinator, RelayKey.of(id, uri), () -> {
            states.favourites().listed(id, uri).ifPresent(copy -> relay.took(id, favourite.alias(), copy));
            states.relayHolds(id, uri);
            return null;
        }, () -> null);
    }
}
