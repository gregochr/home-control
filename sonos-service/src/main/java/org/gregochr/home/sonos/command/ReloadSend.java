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
 *
 * <p>The first load and its Play are one unit, with no check between them: a command accepted meanwhile waits for the
 * coordinator's lock, so it runs after both and wins, and a play-or-pause that found the room stopped by a load without
 * its Play would start it. Anything sent after that pair is sent only if the reload has not been overtaken
 * ({@link ReloadGuard#overtaken}), looked at after the read and right before the send; an overtaken one owes the room
 * nothing.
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
            return owed(spec, failure, false);
        }
        String target = relayUri == null ? favourite.uri() : relayUri;
        if (!RelayUris.sameMedia(target, now.get().mediaUri())) {
            // Not there yet. Unless the speaker certainly did nothing, it may still arrive and stop the room.
            return spec.move().resume() || !DeviceOutcomes.notDelivered(failure)
                ? owed(spec, failure, false) : new Sent(ReloadSpec.Result.FAILED, failure, false);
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
        if (ReloadGuard.overtaken(spec, transport)) {
            return owed(spec, failure, true);
        }
        // Shutting down: the relay's address is not played again, but the station may still be loaded.
        if (spec.move().relayed() && spec.gate().closed()) {
            return station(run, spec, favourite, failure, target);
        }
        if (hold.resume(run, coordinator) instanceof CallResult.Ok<Void>) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        return playedTwice(run, spec, favourite, failure, target);
    }

    /** Play failed twice. Read again: only a room found stopped with what was set is sent anything more. */
    private Sent playedTwice(Run run, ReloadSpec spec, Favourite favourite, CallResult.Failure<?> failure,
                             String target) {
        Optional<Playing> now = read(run, spec.coordinator());
        if (now.isEmpty() || now.get().mediaUri() == null) {
            return owed(spec, failure, true);
        }
        if (!RelayUris.sameMedia(target, now.get().mediaUri())) {
            return new Sent(ReloadSpec.Result.MOVED_ON, failure, false);
        }
        if (heard(now.get())) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        if (now.get().transport() == TransportState.PAUSED) {
            return new Sent(ReloadSpec.Result.FELL_BACK, failure, true);
        }
        if (now.get().transport() != TransportState.STOPPED || !spec.move().relayed()) {
            return owed(spec, failure, true);
        }
        return station(run, spec, favourite, failure, target);
    }

    /** The station's own address, after the relay's would not play; a load that fails is read, not taken on trust. */
    private Sent station(Run run, ReloadSpec spec, Favourite favourite, CallResult.Failure<?> failure,
                         String relayTarget) {
        PlayerId coordinator = spec.coordinator();
        Sent fellBack = new Sent(ReloadSpec.Result.FELL_BACK, failure, true);
        if (ReloadGuard.overtaken(spec, transport)) {
            return owed(spec, failure, true);
        }
        if (hold.load(run, coordinator, favourite, null, true) instanceof CallResult.Ok<Void>) {
            return fellBack;
        }
        Optional<Playing> now = read(run, coordinator);
        if (now.isEmpty() || now.get().mediaUri() == null) {
            return owed(spec, failure, true);
        }
        boolean own = RelayUris.sameMedia(favourite.uri(), now.get().mediaUri());
        if (!own && !RelayUris.sameMedia(relayTarget, now.get().mediaUri())) {
            return new Sent(ReloadSpec.Result.MOVED_ON, failure, false);
        }
        boolean leftBe = now.get().transport() == TransportState.PAUSED || own && heard(now.get());
        return leftBe ? fellBack : owed(spec, failure, true);
    }

    /**
     * The room is owed its music, unless it has since been told what to play. Nothing more is sent here once it has
     * been commanded or regrouped, but a ramp or a grouping command leaves the debt to be paid after it.
     */
    private Sent owed(ReloadSpec spec, CallResult.Failure<?> failure, boolean loaded) {
        if (spec.unchanged().unsaid()) {
            return new Sent(ReloadSpec.Result.OWED, failure, loaded);
        }
        return new Sent(loaded ? ReloadSpec.Result.FELL_BACK : ReloadSpec.Result.FAILED, failure, loaded);
    }

    private Optional<Playing> read(Run run, PlayerId coordinator) {
        return transport.playing(coordinator, run::callDeadline) instanceof CallResult.Ok<Playing> ok
            ? Optional.of(ok.value()) : Optional.empty();
    }

    private static boolean heard(Playing now) {
        return now.transport() == TransportState.PLAYING || now.transport() == TransportState.TRANSITIONING;
    }
}
