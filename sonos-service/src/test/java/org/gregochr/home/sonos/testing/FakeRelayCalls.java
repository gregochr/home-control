package org.gregochr.home.sonos.testing;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;

/** The radio relay's calls of {@link FakeSonos}, and what each fake player is loaded with. */
abstract class FakeRelayCalls implements SonosTransport {

    final Map<PlayerId, TransportState> transports = new ConcurrentHashMap<>();
    private final Map<PlayerId, String> media = new ConcurrentHashMap<>();
    private final Map<PlayerId, String> tracks = new ConcurrentHashMap<>();
    private final List<Applied> applied = new CopyOnWriteArrayList<>();
    private final List<Applied> deferred = new CopyOnWriteArrayList<>();
    private final List<Runnable> onTheWay = new CopyOnWriteArrayList<>();

    private record Applied(Step step, PlayerId player, CallResult.Failure<?> failure) {
    }

    private final List<String> loaded = new CopyOnWriteArrayList<>();
    private final List<String> loadedTitles = new CopyOnWriteArrayList<>();
    private final List<ItemPlay> items = new CopyOnWriteArrayList<>();
    private final List<Favourite> stationPlays = new CopyOnWriteArrayList<>();

    /** The favourites this household lists. */
    abstract CallResult<List<Favourite>> favouritesRead();

    /** The favourite of an id as this household lists it, or a plain one of the URI. */
    private Favourite listed(String favouriteId, String uri) {
        Favourite plain = new Favourite(favouriteId, favouriteId, FavouriteType.INSTANT_PLAY, uri, null, null, null,
            null);
        return favouritesRead() instanceof CallResult.Ok<List<Favourite>> ok
            ? ok.value().stream().filter(found -> FavouriteIds.of(found.id()).equals(favouriteId)).findFirst()
                .orElse(plain) : plain;
    }

    /** Logs a call and answers it, unless it is to fail or wait. */
    abstract <T> CallResult<T> run(Step step, PlayerId player, Deadline deadline, String text,
                                   Supplier<CallResult<T>> work);

    /** What any favourite's play does, and what it answers. */
    abstract CallResult<FavouritePlay> playedFavourite(String favouriteId, Deadlines deadlines);

    /** Sets what a fake player reports to a direct read of what it is loaded with and playing. */
    public void loadedOf(int player, String mediaUri, String trackUri) {
        keep(media, FakeIds.player(player), mediaUri);
        keep(tracks, FakeIds.player(player), trackUri);
    }

    /**
     * Each load asked for: the player, the URI and metadata of the favourite it was given, and {@code relay} if it was
     * sent the relay's address.
     */
    public List<String> loadedFavourites() {
        return List.copyOf(loaded);
    }

    /** The title of each favourite or station loaded, in order. */
    public List<String> loadedTitles() {
        return List.copyOf(loadedTitles);
    }

    /** What a fake player is loaded with now. */
    public String mediaNow(int player) {
        return media.get(FakeIds.player(player));
    }

    /** The track address a fake player reports to a direct read. */
    public String trackNow(int player) {
        return tracks.get(FakeIds.player(player));
    }

    /** The transport state of a fake player now. */
    public TransportState transportNow(int player) {
        return transports.getOrDefault(FakeIds.player(player), TransportState.STOPPED);
    }

    private static void keep(Map<PlayerId, String> into, PlayerId player, String value) {
        if (value == null) {
            into.remove(player);
        } else {
            into.put(player, value);
        }
    }

    /**
     * As the real client does it: the relay address is set, which stops the player, and then played; if either fails
     * the favourite is played directly.
     */
    @Override
    public CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, RelaySource relay,
                                                   Deadlines deadlines) {
        CallResult<FavouritePlay> found = playedFavourite(favouriteId, deadlines);
        if (!(found instanceof CallResult.Ok<FavouritePlay> ok)
                || !relay.favouriteUri().equals(ok.value().uri())) {
            relay.missed().accept(null);
            return found;
        }
        CallResult<Void> started = setAndPlay(coordinator, "playFavourite(" + FakeSonos.number(coordinator)
            + ",relay)", relay.relayUri(), true, deadlines);
        if (started instanceof CallResult.Ok<Void>) {
            return new CallResult.Ok<>(new FavouritePlay(ok.value().kind(), ok.value().uri(),
                listed(favouriteId, relay.favouriteUri()), false));
        }
        relay.missed().accept((CallResult.Failure<?>) started);
        return setAndPlay(coordinator, "playFavourite(" + FakeSonos.number(coordinator) + ",direct)",
            relay.favouriteUri(), true, deadlines)
            .map(done -> new FavouritePlay(ok.value().kind(), ok.value().uri(), null, true));
    }

    /** As the real client does a station: no browse; through the relay, and directly if that fails. */
    @Override
    public CallResult<FavouritePlay> playStation(PlayerId coordinator, Favourite station, RelaySource relay,
                                                 Deadlines deadlines) {
        String player = "playStation(" + FakeSonos.number(coordinator) + ",";
        stationPlays.add(station);
        if (relay != null) {
            CallResult<Void> started = setAndPlay(coordinator, player + "relay)", relay.relayUri(), true, deadlines);
            if (started instanceof CallResult.Ok<Void>) {
                return new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.PLAYED, relay.favouriteUri(), station,
                    false));
            }
            relay.missed().accept((CallResult.Failure<?>) started);
        }
        return setAndPlay(coordinator, player + "direct)", station.uri(), true, deadlines)
            .map(done -> new FavouritePlay(FavouritePlay.Kind.PLAYED, station.uri(), null, relay != null));
    }

    /** The stations played so far, as they were given. */
    public List<Favourite> stationPlays() {
        return List.copyOf(stationPlays);
    }

    @Override
    public CallResult<Void> load(PlayerId coordinator, Favourite favourite, String relayUri, boolean play,
                                 Deadlines deadlines) {
        String text = "load(" + FakeSonos.number(coordinator) + "," + (relayUri == null ? "own" : "relay") + ","
            + (play ? "play" : "keep") + ")";
        loaded.add(FakeSonos.number(coordinator) + " " + favourite.uri() + " " + favourite.metadata()
            + (relayUri == null ? "" : " relay"));
        loadedTitles.add(favourite.title());
        return setAndPlay(coordinator, text, relayUri == null ? favourite.uri() : relayUri, play, deadlines);
    }

    @Override
    public CallResult<Void> clear(PlayerId coordinator, Deadline deadline) {
        return run(Step.SET_URI, coordinator, deadline, "clear(" + FakeSonos.number(coordinator) + ")", () -> {
            media.put(coordinator, "");
            transports.put(coordinator, TransportState.STOPPED);
            return new CallResult.Ok<>(null);
        });
    }

    /**
     * Makes the next call of a step to one player take effect and still fail, as a call that timed out may have.
     */
    public void failAfterApplying(Step step, int player, CallResult.Failure<?> failure) {
        applied.add(new Applied(step, FakeIds.player(player), failure));
    }

    private CallResult<Void> setAndPlay(PlayerId coordinator, String text, String uri, boolean play,
                                        Deadlines deadlines) {
        CallResult<Void> set = late(Step.SET_URI, coordinator, run(Step.SET_URI, coordinator, deadlines.next(), text,
            () -> {
                Runnable arrive = () -> {
                    media.put(coordinator, uri);
                    transports.put(coordinator, TransportState.STOPPED);
                };
                for (Applied held : deferred) {
                    if (held.player().equals(coordinator) && deferred.remove(held)) {
                        onTheWay.add(arrive);
                        return held.failure().retype();
                    }
                }
                arrive.run();
                return new CallResult.Ok<>(null);
            }));
        return play ? set.flatMap(done -> late(Step.PLAY, coordinator, play(coordinator, deadlines.next()))) : set;
    }

    private CallResult<Void> late(Step step, PlayerId player, CallResult<Void> result) {
        for (Applied failure : applied) {
            if (failure.step() == step && failure.player().equals(player) && applied.remove(failure)) {
                return failure.failure().retype();
            }
        }
        return result;
    }

    /** Makes the next SetAVTransportURI to a player time out and arrive only when {@link #applyNow} says. */
    public void applyLater(Step step, int player, CallResult.Failure<?> failure) {
        deferred.add(new Applied(step, FakeIds.player(player), failure));
    }

    /** Lets every call held back by {@link #applyLater} arrive. */
    public void applyNow() {
        onTheWay.forEach(Runnable::run);
        onTheWay.clear();
    }

    /** A Play sent to a player that has something loaded starts it. */
    void started(PlayerId player) {
        if (media.containsKey(player)) {
            transports.put(player, TransportState.PLAYING);
        }
    }

    @Override
    public CallResult<Playing> playing(PlayerId coordinator, Deadlines deadlines) {
        return run(Step.TRANSPORT_INFO, coordinator, deadlines.next(),
            "playing(" + FakeSonos.number(coordinator) + ")", () -> new CallResult.Ok<>(new Playing(
                transports.getOrDefault(coordinator, TransportState.STOPPED), media.get(coordinator),
                tracks.get(coordinator))));
    }

    @Override
    public CallResult<Void> playItem(PlayerId coordinator, ItemTarget target, Deadlines addDeadlines,
                                     Deadlines deadlines) {
        Deadline add = addDeadlines.next();
        Deadline other = deadlines.next();
        return run(Step.PLAY, coordinator, other,
            "playItem(" + FakeSonos.number(coordinator) + "," + target.item().type().label() + ")", () -> {
                items.add(new ItemPlay(target, add, other));
                return new CallResult.Ok<>(null);
            });
    }

    /** The items played so far, each with the deadlines of its adding and of another call. */
    public List<ItemPlay> items() {
        return List.copyOf(items);
    }
}
