package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;

/**
 * A reload's calls, made with the coordinator's lock held. A load is a SetAVTransportURI, which stops the room, and
 * then a Play, and either can fail: the room is then read, Play is tried once more, a move to the relay gives way to
 * the station, and a room still stopped is reported as owed its music (docs/STEP-11.md 3.5).
 *
 * <p>The first load and its Play are one unit, with no check between them: a command accepted meanwhile waits for the
 * coordinator's lock, so it runs after both and wins, and a play-or-pause that found the room stopped by a load without
 * its Play would start it. Anything sent after that pair is sent only if the room still may be played, looked at after
 * the read and right before the send; one that may not is left owed, and {@link RecoveryGate} decides about it.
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

        /**
         * Whether the address certainly never reached the speaker, and nothing was sent after it: the connection was
         * never made, or the speaker refused it. A timeout or a reset after the request went out is not certain.
         */
        boolean undelivered() {
            return !loaded && failure != null && failure.step() == Step.SET_URI
                && DeviceOutcomes.notDelivered(failure)
                && (result == ReloadSpec.Result.FAILED || result == ReloadSpec.Result.OWED);
        }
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
        // Taken before Play can go out: what is reported from here on is of this load.
        Mark stamp = spec.gate().loading(coordinator, relayUri == null ? favourite.uri() : relayUri);
        boolean took = false;
        boolean never = false;
        try {
            Sent sent = send(run, spec, favourite, play, stamp);
            took = sent.loaded();
            never = sent.undelivered();
            return sent;
        } finally {
            spec.gate().ended(coordinator, took, play);
            if (never) {
                spec.gate().unstamp(coordinator);
            }
        }
    }

    private Sent send(Run run, ReloadSpec spec, Favourite favourite, boolean play, Mark stamp) {
        PlayerId coordinator = spec.coordinator();
        String relayUri = spec.move().relayUri();
        CallResult<Void> first = hold.load(run, coordinator, favourite, relayUri, play);
        if (!(first instanceof CallResult.Failure<Void> failure)) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        if (!play) {
            return new Sent(ReloadSpec.Result.FAILED, failure, false);
        }
        return recover(run, spec, favourite, failure, stamp);
    }

    /** After a load that was to play and failed: what the room holds now, and what can still be done for it. */
    private Sent recover(Run run, ReloadSpec spec, Favourite favourite, CallResult.Failure<?> failure,
                         Mark stamp) {
        PlayerId coordinator = spec.coordinator();
        String relayUri = spec.move().relayUri();
        Optional<Playing> now = read(run, spec);
        if (now.isEmpty()) {
            return owed(failure, false);
        }
        String target = relayUri == null ? favourite.uri() : relayUri;
        if (!RelayUris.sameMedia(target, now.get().mediaUri())) {
            // Not there yet. Unless the speaker certainly did nothing, it may still arrive and stop the room.
            return spec.move().resume() || !DeviceOutcomes.notDelivered(failure)
                ? owed(failure, false) : new Sent(ReloadSpec.Result.FAILED, failure, false);
        }
        if (heard(now.get())) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        // Asked before what was seen: that it is paused now is what counts, though pausing is seeing it.
        if (now.get().transport() == TransportState.PAUSED) {
            return new Sent(ReloadSpec.Result.FELL_BACK, failure, true);
        }
        if (spec.gate().seenSince(coordinator, stamp)) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        return playAgain(run, spec, favourite, failure, target, stamp);
    }

    /** The room holds the new address and is stopped: Play once more, then for the relay the station. */
    private Sent playAgain(Run run, ReloadSpec spec, Favourite favourite, CallResult.Failure<?> failure,
                           String target, Mark stamp) {
        PlayerId coordinator = spec.coordinator();
        if (!mayPlay(spec)) {
            return owed(failure, true);
        }
        // Shutting down: the relay's address is not played again, but the station may still be loaded.
        if (spec.move().relayed() && spec.gate().closed()) {
            return station(run, spec, favourite, failure, target);
        }
        if (hold.resume(run, coordinator) instanceof CallResult.Ok<Void>) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        return playedTwice(run, spec, favourite, failure, target, stamp);
    }

    /** Play failed twice. Read again: only a room found stopped with what was set is sent anything more. */
    private Sent playedTwice(Run run, ReloadSpec spec, Favourite favourite, CallResult.Failure<?> failure,
                             String target, Mark stamp) {
        Optional<Playing> now = read(run, spec);
        if (now.isEmpty() || now.get().mediaUri() == null) {
            return owed(failure, true);
        }
        if (!RelayUris.sameMedia(target, now.get().mediaUri())) {
            return new Sent(ReloadSpec.Result.MOVED_ON, failure, false);
        }
        if (heard(now.get())) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        // Asked before what was seen: that it is paused now is what counts, though pausing is seeing it.
        if (now.get().transport() == TransportState.PAUSED) {
            return new Sent(ReloadSpec.Result.FELL_BACK, failure, true);
        }
        if (spec.gate().seenSince(spec.coordinator(), stamp)) {
            return new Sent(ReloadSpec.Result.SENT, null, true);
        }
        if (now.get().transport() != TransportState.STOPPED || !spec.move().relayed()) {
            return owed(failure, true);
        }
        return station(run, spec, favourite, failure, target);
    }

    /** The station's own address, after the relay's would not play; a load that fails is read, not taken on trust. */
    private Sent station(Run run, ReloadSpec spec, Favourite favourite, CallResult.Failure<?> failure,
                         String relayTarget) {
        PlayerId coordinator = spec.coordinator();
        Sent fellBack = new Sent(ReloadSpec.Result.FELL_BACK, failure, true);
        if (!mayPlay(spec)) {
            return owed(failure, true);
        }
        // The station's own address is a load of its own to the speaker's reports.
        spec.gate().begin(coordinator, favourite.uri());
        if (hold.load(run, coordinator, favourite, null, true) instanceof CallResult.Ok<Void>) {
            return fellBack;
        }
        Optional<Playing> now = read(run, spec);
        if (now.isEmpty() || now.get().mediaUri() == null) {
            return owed(failure, true);
        }
        boolean own = RelayUris.sameMedia(favourite.uri(), now.get().mediaUri());
        if (!own && !RelayUris.sameMedia(relayTarget, now.get().mediaUri())) {
            return new Sent(ReloadSpec.Result.MOVED_ON, failure, false);
        }
        boolean leftBe = now.get().transport() == TransportState.PAUSED || own && heard(now.get());
        return leftBe ? fellBack : owed(failure, true);
    }

    /** Whether a further Play may follow the load: nothing has been asked of the room since. */
    private boolean mayPlay(ReloadSpec spec) {
        return !ReloadGuard.overtaken(spec, transport) && (spec.recovery() == null
            ? !spec.gate().silent(spec.coordinator()) : spec.recovery().ask() == Recovery.Answer.START);
    }

    /** The room is owed its music. Whether it may still have it is asked of {@link RecoveryGate} at each try. */
    private static Sent owed(CallResult.Failure<?> failure, boolean loaded) {
        return new Sent(ReloadSpec.Result.OWED, failure, loaded);
    }

    private Optional<Playing> read(Run run, ReloadSpec spec) {
        if (!(transport.playing(spec.coordinator(), run::callDeadline) instanceof CallResult.Ok<Playing> ok)) {
            return Optional.empty();
        }
        spec.gate().found(spec.coordinator(), ok.value().transport(), ok.value().mediaUri());
        return Optional.of(ok.value());
    }

    private static boolean heard(Playing now) {
        return now.transport() == TransportState.PLAYING || now.transport() == TransportState.TRANSITIONING;
    }
}
