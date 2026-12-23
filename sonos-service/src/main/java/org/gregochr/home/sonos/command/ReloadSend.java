package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;

/**
 * A reload's calls, made with the coordinator's lock held. A load is a SetAVTransportURI, which stops the room, and
 * then a Play, and either can fail: the room is then read, Play is tried once more, a move to the relay gives way to
 * the station, and a room still stopped is reported as owed its music (docs/STEP-11.md 3.5).
 */
final class ReloadSend {

    /**
     * What the calls came to.
     *
     * @param result what became of the reload
     * @param failure the failure the command reports, or null
     * @param loaded whether the room holds the favourite now
     */
    record Sent(ReloadSpec.Result result, CallResult.Failure<?> failure, boolean loaded) {
    }

    private final CoordinatorHold hold;
    private final SonosTransport transport;

    ReloadSend(CoordinatorHold hold, SonosTransport transport) {
        this.hold = hold;
        this.transport = transport;
    }

    /** Empties a coordinator of a relay address whose favourite is no longer known. */
    Sent clear(Run run, PlayerId coordinator) {
        return hold.clear(run, coordinator) instanceof CallResult.Failure<Void> failure
            ? new Sent(ReloadSpec.Result.FAILED, failure, false) : new Sent(ReloadSpec.Result.SENT, null, false);
    }

    Sent load(Run run, ReloadSpec spec, Favourite favourite, boolean play) {
        PlayerId coordinator = spec.coordinator();
        String relayUri = spec.move().relayUri();
        CallResult<Void> first = hold.load(run, coordinator, favourite, relayUri, play);
        if (!(first instanceof CallResult.Failure<Void> failure)) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        if (!play) {
            return new Sent(ReloadSpec.Result.FAILED, failure, false);
        }
        return recover(run, spec, favourite, failure);
    }

    /** After a load that was to play and failed: what the room holds now, and what can still be done for it. */
    private Sent recover(Run run, ReloadSpec spec, Favourite favourite, CallResult.Failure<?> failure) {
        PlayerId coordinator = spec.coordinator();
        String relayUri = spec.move().relayUri();
        Optional<Playing> now = read(run, coordinator);
        if (now.isEmpty()) {
            return new Sent(ReloadSpec.Result.OWED, failure, false);
        }
        String target = relayUri == null ? favourite.uri() : relayUri;
        if (!RelayUris.sameMedia(target, now.get().mediaUri())) {
            // Not there yet. Unless the speaker certainly did nothing, it may still arrive and stop the room.
            ReloadSpec.Result result = spec.move().resume() || !DeviceOutcomes.notDelivered(failure)
                ? ReloadSpec.Result.OWED : ReloadSpec.Result.FAILED;
            return new Sent(result, failure, false);
        }
        if (heard(now.get())) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        if (now.get().transport() == TransportState.PAUSED) {
            return new Sent(ReloadSpec.Result.FELL_BACK, failure, true);
        }
        return playAgain(run, spec, favourite, failure, target);
    }

    /** The room holds the new address and is stopped: Play once more, then for the relay the station. */
    private Sent playAgain(Run run, ReloadSpec spec, Favourite favourite, CallResult.Failure<?> failure,
                           String target) {
        PlayerId coordinator = spec.coordinator();
        if (hold.resume(run, coordinator) instanceof CallResult.Ok<Void> || playing(run, coordinator, target)) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        if (spec.move().relayed() && station(run, coordinator, favourite)) {
            return new Sent(ReloadSpec.Result.FELL_BACK, failure, true);
        }
        return new Sent(ReloadSpec.Result.OWED, failure, true);
    }

    /** Whether loading the station directly left the room playing it. */
    private boolean station(Run run, PlayerId coordinator, Favourite favourite) {
        return hold.load(run, coordinator, favourite, null, true) instanceof CallResult.Ok<Void>
            || playing(run, coordinator, favourite.uri());
    }

    private boolean playing(Run run, PlayerId coordinator, String uri) {
        return read(run, coordinator).filter(now -> heard(now) && RelayUris.sameMedia(uri, now.mediaUri()))
            .isPresent();
    }

    private Optional<Playing> read(Run run, PlayerId coordinator) {
        return transport.playing(coordinator, run::callDeadline) instanceof CallResult.Ok<Playing> ok
            ? Optional.of(ok.value()) : Optional.empty();
    }

    private static boolean heard(Playing now) {
        return now.transport() == TransportState.PLAYING || now.transport() == TransportState.TRANSITIONING;
    }
}
