package org.gregochr.home.sonos.command;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.Catalogue;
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

    /** The steps of a play from which on the speaker may hold something new. */
    private static final Set<Step> LOADING = Set.of(Step.SET_URI, Step.PLAY, Step.SEEK, Step.ADD_TO_QUEUE,
        Step.REMOVE_TRACKS, Step.SET_PLAY_MODE);

    private static boolean neverLoaded(CallResult.Failure<?> failure) {
        return !LOADING.contains(failure.step())
            || failure.step() == Step.SET_URI && DeviceOutcomes.notDelivered(failure);
    }

    /** Opens the favourite's station if it can be relayed, which waits: call it before any lock is taken. */
    PlayMark open(Run run, PlaySpec spec) {
        Favourite station = station(spec);
        RelayHook.Offer offer = offer(run, spec);
        if (offer != null) {
            note(coordinator(run), spec, offer.source().favouriteUri());
        }
        PlayLoad load = new PlayLoad(states, station, ownAddress(spec, station));
        return new PlayMark() {
            @Override
            public void begin(PlayerId coordinator) {
                relay.begin(coordinator, offer == null ? null : offer.source().relayUri());
                // With an offer, which address is sent is decided in the gate, below.
                if (offer == null) {
                    load.sendingDirect(coordinator);
                }
            }

            @Override
            public void end(PlayerId coordinator, CallResult<FavouritePlay> result) {
                ended(coordinator, load, result);
            }

            @Override
            public Favourite station() {
                return station;
            }

            @Override
            public RelaySource relay() {
                // A play that cannot use the relay sends the favourite's own address: it says so first.
                return offer == null ? null : offer.source().telling(failure -> load.instead(
                    offer.source().favouriteUri(), failure == null || neverLoaded(failure)));
            }

            @Override
            public <T> T gated(PlayerId coordinator, Supplier<T> relayed, Supplier<T> direct) {
                RelayKey key = RelayKey.of(spec.relayId(), offer.source().favouriteUri());
                return relay.send(coordinator, key, () -> {
                    // The load's stamp, taken before its Play can go out.
                    relay.stamp(coordinator);
                    load.sending(coordinator, offer.source().relayUri());
                    return relayed.get();
                }, () -> {
                    load.sendingDirect(coordinator);
                    return direct.get();
                });
            }

            @Override
            public void played(PlayerId coordinator, PlaySpec played, FavouritePlay result) {
                mark(coordinator, played, result);
                relay.played(coordinator, played, result, offer);
            }
        };
    }

    private void mark(PlayerId coordinator, PlaySpec played, FavouritePlay result) {
        // State reads an item from the speaker's address; a station's note, written before the load, has it name no
        // favourite. The relay lets go of the room, or takes note of it.
        if (played instanceof FavouriteSpec favourite) {
            states.playedFavourite(coordinator, favourite.alias(), result.uri());
        } else if (played instanceof StreamSpec stream) {
            states.playedStream(coordinator, stream.stream().title(), result.uri());
        }
    }

    /** The address a play sends when the relay has no part, as far as it is known beforehand. */
    private String ownAddress(PlaySpec spec, Favourite station) {
        return switch (spec) {
            case StreamSpec stream -> stream.stream().uri();
            case FavouriteSpec favourite -> states.catalogue().favourites().stream()
                .filter(entry -> entry.id().equals(favourite.favouriteId())).map(Catalogue.FavouriteEntry::uri)
                .filter(Objects::nonNull).findFirst().orElse(null);
            case ItemSpec _ -> station == null ? null : station.uri();
        };
    }

    private void ended(PlayerId coordinator, PlayLoad load, CallResult<FavouritePlay> result) {
        relay.ended(coordinator, result instanceof CallResult.Ok<FavouritePlay>);
        // One that failed before anything was loaded loaded nothing: what it was to replace goes on.
        boolean never = result instanceof CallResult.Failure<FavouritePlay> failure && neverLoaded(failure);
        if (never) {
            relay.unstamp(coordinator);
        }
        load.ended(result, never);
    }

    /**
     * The station a play of a station by its number loads: called what the caller calls it, else what a favourite of
     * it is called, else its number; with that favourite's picture.
     */
    private Favourite station(PlaySpec spec) {
        if (!(spec instanceof ItemSpec item) || !item.isStation()) {
            return null;
        }
        String number = item.target().item().id();
        Optional<Favourite> favourite = states.favouriteOfStation(number);
        String title = item.target().title().isEmpty()
            ? favourite.map(Favourite::title).orElse("") : item.target().title();
        return GlobalPlayer.station(number, title,
            favourite.map(Favourite::artUri).orElse(null));
    }

    private RelayHook.Offer offer(Run run, PlaySpec spec) {
        String id = spec.relayId();
        return id == null ? null : relay.offer(id, coordinator(run)).orElse(null);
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
    private void note(PlayerId coordinator, PlaySpec spec, String uri) {
        String id = spec.relayId();
        relay.send(coordinator, RelayKey.of(id, uri), () -> {
            states.listed(id, uri).ifPresent(copy -> relay.took(id, spec.alias(), copy));
            states.relayHolds(id, uri);
            return null;
        }, () -> null);
    }
}
