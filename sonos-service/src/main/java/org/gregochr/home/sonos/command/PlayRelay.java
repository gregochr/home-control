package org.gregochr.home.sonos.command;

import java.util.function.Supplier;
import java.util.Set;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.CallResult;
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
    /** The steps of a play from which on the speaker may hold something new. */
    private static final Set<Step> LOADING = Set.of(Step.SET_URI, Step.PLAY, Step.SEEK, Step.ADD_TO_QUEUE,
        Step.REMOVE_TRACKS, Step.SET_PLAY_MODE);

    private static boolean neverLoaded(CallResult.Failure<?> failure) {
        return !LOADING.contains(failure.step())
            || failure.step() == Step.SET_URI && DeviceOutcomes.notDelivered(failure);
    }

    PlayMark open(Run run, PlaySpec spec) {
        RelayHook.Offer offer = offer(run, spec);
        if (offer != null) {
            note(coordinator(run), (FavouriteSpec) spec, offer.source().favouriteUri());
        }
        return new PlayMark() {
            private RelayGate.Undelivered armed = missing -> { };

            @Override
            public void begin(PlayerId coordinator) {
                relay.begin(coordinator, offer == null ? null : offer.source().relayUri());
            }

            @Override
            public void end(PlayerId coordinator, CallResult<FavouritePlay> result) {
                relay.ended(coordinator, result instanceof CallResult.Ok<FavouritePlay>);
                // One that failed before anything was loaded loaded nothing: what it was to replace goes on.
                if (result instanceof CallResult.Failure<FavouritePlay>) {
                    relay.unchecked(coordinator);
                }
                if (result instanceof CallResult.Failure<FavouritePlay> failure && neverLoaded(failure)) {
                    relay.unstamp(coordinator);
                    // The person is told of the failure: it makes no debt of its own.
                    armed.load(false);
                }
            }

            @Override
            public RelaySource relay() {
                return offer == null ? null : offer.source();
            }

            @Override
            public <T> T gated(PlayerId coordinator, Supplier<T> relayed, Supplier<T> direct) {
                // Only a favourite is offered the relay.
                RelayKey key = RelayKey.of(((FavouriteSpec) spec).favouriteId(), offer.source().favouriteUri());
                return relay.send(coordinator, key, () -> {
                    // The load's stamp, taken before its Play can go out, and with it the check.
                    relay.checking(coordinator, key, offer.station(), offer.since());
                    relay.stamp(coordinator);
                    armed = relay.arm(coordinator, key, false);
                    return relayed.get();
                }, direct);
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
            states.listed(id, uri).ifPresent(copy -> relay.took(id, favourite.alias(), copy));
            states.relayHolds(id, uri);
            return null;
        }, () -> null);
    }
}
