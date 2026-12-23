package org.gregochr.home.sonos.testing;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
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

    @Override
    public CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, RelaySource relay,
                                                   Deadlines deadlines) {
        String text = "playFavourite(" + FakeSonos.number(coordinator) + ",relay)";
        return run(Step.PLAY, coordinator, deadlines.next(), text, () -> {
            CallResult<FavouritePlay> played = playedFavourite(favouriteId, deadlines);
            if (played instanceof CallResult.Ok<FavouritePlay> ok && relay.favouriteUri().equals(ok.value().uri())) {
                media.put(coordinator, relay.relayUri());
                transports.put(coordinator, TransportState.PLAYING);
                return new CallResult.Ok<>(new FavouritePlay(ok.value().kind(), ok.value().uri(), true));
            }
            return played;
        });
    }

    @Override
    public CallResult<Void> load(PlayerId coordinator, Favourite favourite, String relayUri, boolean play,
                                 Deadlines deadlines) {
        String text = "load(" + FakeSonos.number(coordinator) + "," + (relayUri == null ? "own" : "relay") + ","
            + (play ? "play" : "keep") + ")";
        return run(Step.PLAY, coordinator, deadlines.next(), text, () -> {
            media.put(coordinator, relayUri == null ? favourite.uri() : relayUri);
            transports.put(coordinator, play ? TransportState.PLAYING : TransportState.STOPPED);
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<Playing> playing(PlayerId coordinator, Deadlines deadlines) {
        return run(Step.TRANSPORT_INFO, coordinator, deadlines.next(),
            "playing(" + FakeSonos.number(coordinator) + ")", () -> new CallResult.Ok<>(new Playing(
                transports.getOrDefault(coordinator, TransportState.STOPPED), media.get(coordinator),
                tracks.get(coordinator))));
    }
}
