package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;

/**
 * What one speaker has been known to do, told apart from what our own loads did to it: when it was last seen playing
 * or paused, when someone else stopped it, and what address our load replaced (docs/STEP-11.md 3.5).
 */
final class SpeakerHistory {

    /** How long after a load its first report of playing is taken to be its own. */
    private static final long OWN_WITHIN_NANOS = Ticker.nanos(Duration.ofSeconds(30));

    private static final Set<TransportState> MOVING =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);
    private static final Set<TransportState> SEEN = Set.of(TransportState.PLAYING, TransportState.PAUSED);

    /** What a report says, beyond the state itself. */
    enum Change {
        /** Of what our load replaced: it says nothing of what was loaded. */
        STALE,
        /** Nothing of anyone's doing. */
        NONE,
        /** Someone else stopped the room. */
        STOPPED,
        /** A stop that may be our own load's, arriving late: the speaker is to be read. */
        DOUBTED,
        /** The room is reported playing. */
        PLAYING
    }

    /** When the room was last reported or found playing or paused. */
    private Mark seen;
    private Mark loaded = new Mark(0, 0);
    /** The stamp before that one. */
    private Mark before = loaded;
    /** What the speaker was last known to do, by a report or a read; null when nobody knows. */
    private TransportState known;
    /** Whether a load of our own is under way, and what a read at its end found. */
    private boolean underLoad;
    private TransportState endsIn;
    /** The address the load under way asks for. */
    private String asked;
    /** The address the last load replaces, while the speaker may still show it. */
    private String replaced;
    /** Whether what was last known was of that address. */
    private boolean knownOld;
    /** Whether the load was seen to start, and whether its own stop was seen. */
    private boolean started;
    private boolean ownStop;
    /** After a load that took: the next stop is judged as after it, until the room is seen moving. */
    private boolean armed;
    /** The address of a load that failed, which may yet arrive and stop the room. */
    private String awaited;
    /** Whether this service has loaded anything here since it started. */
    private boolean begun;
    /** The last state known that was not merely opening: it outlasts a spell out of reach. */
    private TransportState settled;
    /** Whether the last report was a change into playing. */
    private boolean changed;
    /** The number of the first report of opening or playing since it was last stopped or paused. */
    private long stirred;
    /** The number of the last report of stopped or paused. */
    private long quietSeen;
    /** The last report of playing. */
    private Mark playedAt;
    /** The address the last report or read of playing showed. */
    private String playedOn;
    /** The last report or read of paused, and the address it showed. */
    private Mark pausedAt;
    private String pausedOn;
    /** The load the last report of playing was the first of, soon after it, or zero. */
    private long firstOf;
    /** Whether the speaker has been out of reach since the last load was begun. */
    private boolean lost;
    /** What was known before the load under way. */
    private TransportState knownBefore;
    /** The addresses as they were before the load under way, for one that never goes out. */
    private Addresses heldBefore;

    /** What was replaced, asked for and still awaited. */
    private record Addresses(String replaced, String asked, String awaited) {
    }

    /** A stop not yet judged. */
    private Mark doubt;

    /**
     * A speaker reported its state, holding {@code uri}. A change into stopped, from playing or opening, is someone's
     * silence, unless it is our own load's: between the load and the answer to its Play it is ours until the load is
     * seen to start. The first stop after a load that took, with the load's own never seen, may be that one arriving
     * late, and is doubted.
     */
    synchronized Change observed(TransportState state, Mark at, String uri) {
        boolean old = stale(uri);
        if (underLoad && state == TransportState.STOPPED && !started) {
            ownStop = true;
            return old ? Change.STALE : Change.NONE;
        }
        // A stop is someone's whatever address it shows; nothing else of a replaced address says anything.
        Change change = judge(state, at, uri, old);
        note(state, at, old, uri);
        return old && change != Change.STOPPED ? Change.STALE : change;
    }

    private Change judge(TransportState state, Mark at, String uri, boolean old) {
        if (state == TransportState.STOPPED) {
            return stopped(at, uri, old);
        }
        if (MOVING.contains(state) && !old) {
            started |= underLoad;
            armed = false;
            doubt = null;
        }
        return state == TransportState.PLAYING && !old ? Change.PLAYING : Change.NONE;
    }

    private Change stopped(Mark at, String uri, boolean old) {
        if (awaited != null && shows(uri, awaited)) {
            awaited = null;
            return Change.NONE;
        }
        boolean after = armed;
        armed = false;
        // A stop that shows neither the address last loaded nor the one it replaced is a change of source, as when the
        // room is regrouped, not a stop of that music.
        if (!old && elsewhere(uri)) {
            return Change.NONE;
        }
        if (after && !ownStop) {
            doubt = at;
            return Change.DOUBTED;
        }
        if (after || known != null && MOVING.contains(known)) {
            return Change.STOPPED;
        }
        return Change.NONE;
    }

    /** Whether the report shows an address, and it is not the one last loaded. */
    private boolean elsewhere(String uri) {
        return asked != null && uri != null && !shows(uri, asked);
    }

    private static boolean shows(String uri, String address) {
        return uri != null && RelayUris.sameMedia(address, uri);
    }

    /** The last report, if it said playing, as the record of intents takes it. */
    synchronized Intents.Playing playing(Mark at, boolean pending) {
        return new Intents.Playing(at, changed, stirred, quietSeen, pending, firstOf);
    }

    /** Whether the speaker has been out of reach since the last load was begun. */
    synchronized boolean lost() {
        return lost;
    }

    /** A load of ours ended on another address than the one it set out for. */
    synchronized void playedInstead(String uri) {
        asked = uri;
    }

    /** The address it was last said or read to play since the mark, if it was; empty if no address was shown. */
    synchronized Optional<String> playedSince(Mark mark) {
        return playedAt != null && playedAt.seq() > mark.seq()
            ? Optional.of(Objects.toString(playedOn, "")) : Optional.empty();
    }

    /** The address it was last said or read to be paused on since the mark, as {@link #playedSince}. */
    synchronized Optional<String> pausedSince(Mark mark) {
        return pausedAt != null && pausedAt.seq() > mark.seq()
            ? Optional.of(Objects.toString(pausedOn, "")) : Optional.empty();
    }

    /** A read made to judge a late stop found the room playing {@code uri}: seen, as a report would be. */
    synchronized void readPlaying(Mark at, String uri) {
        if (!stale(uri)) {
            playing(at);
            playedOn = uri;
            seen = at;
        }
    }

    /** The last report of playing, while the speaker was last known to be. */
    synchronized Optional<Mark> stillPlaying() {
        return settled == TransportState.PLAYING ? Optional.ofNullable(playedAt) : Optional.empty();
    }

    /** The stop still to be judged, if any. */
    synchronized Optional<Mark> doubt() {
        return Optional.ofNullable(doubt);
    }

    /** The stop has been judged. */
    synchronized boolean judged(Mark stop) {
        boolean waiting = stop.equals(doubt);
        if (waiting) {
            doubt = null;
        }
        return waiting;
    }

    /**
     * A direct read found the room so, holding {@code uri}. During our own load it is only what the load ends with;
     * at any other time it is as good as a report.
     */
    synchronized Change found(TransportState state, Mark at, String uri) {
        if (!underLoad && (armed || !begun) && state == TransportState.STOPPED) {
            // A read says nobody stopped it: only a report is judged against a load, and a room an earlier run left
            // on the relay stopped when that run's relay went.
            note(state, at, stale(uri), uri);
            return Change.NONE;
        }
        if (!underLoad) {
            return observed(state, at, uri);
        }
        endsIn = state;
        note(state, at, stale(uri), uri);
        return Change.NONE;
    }

    private void note(TransportState state, Mark at, boolean old, String uri) {
        // Opening is no state of its own, and what was never known is no change.
        changed = state == TransportState.PLAYING && (settled == TransportState.STOPPED
            || settled == TransportState.PAUSED);
        if (state != TransportState.TRANSITIONING) {
            settled = state;
        }
        if (state == TransportState.STOPPED || state == TransportState.PAUSED) {
            // A pause leaves the address it paused: one that shows none is of before anything was loaded, however late.
            if (!"".equals(uri)) {
                quietSeen = at.seq();
            }
            stirred = 0;
        } else if (stirred == 0) {
            stirred = at.seq();
        }
        if (!old) {
            seenOn(state, at, uri);
        }
        known = state;
        knownOld = old;
        if (!old && SEEN.contains(state)) {
            seen = at;
        }
    }

    /** The address it says it plays or is paused on, of an address that is not the replaced one. */
    private void seenOn(TransportState state, Mark at, String uri) {
        if (state == TransportState.PLAYING) {
            playing(at);
            playedOn = uri;
        } else if (state == TransportState.PAUSED) {
            pausedAt = at;
            pausedOn = uri;
        }
    }

    /** Notes a report of playing, and whether it is the first of our last load, soon after it. */
    private void playing(Mark at) {
        boolean first = loaded.seq() > 0 && (playedAt == null || playedAt.seq() < loaded.seq())
            && at.at() - loaded.at() < OWN_WITHIN_NANOS;
        firstOf = first ? loaded.seq() : 0;
        playedAt = at;
    }

    /** Nothing is known of what the speaker does: it could not be reached. */
    synchronized void unknown() {
        lost = true;
        // What it says when it is found again is no report of a stop: it may have happened either way.
        armed = false;
        known = null;
        // Nor is its first word a change into playing made in front of us: a pause pressed here stands.
        settled = null;
    }

    /**
     * Our own load of {@code target} (null if the address is not known) is about to go out: what the speaker does
     * until it ends is our doing, and a report that still shows the address it replaces is of what was there before.
     */
    synchronized void begin(String target, String media) {
        if (!underLoad) {
            knownBefore = known;
        }
        underLoad = true;
        begun = true;
        lost = false;
        known = null;
        endsIn = null;
        asked = target;
        started = false;
        ownStop = false;
        armed = false;
        awaited = null;
        doubt = null;
        replaced = target == null || media == null || RelayUris.sameMedia(media, target) ? null : media;
    }

    /** The load has ended; {@code took} says whether its calls were all accepted. */
    synchronized void end(boolean took, boolean played) {
        underLoad = false;
        if (took && knownOld) {
            // What was last heard is of before a load the speaker holds: its own stop may still be on the way.
            known = null;
        }
        if (endsIn == TransportState.STOPPED) {
            known = endsIn;
        }
        if (!played && known == null) {
            // Nothing was heard, and nothing was to change what the speaker does.
            known = knownBefore;
        }
        if (took) {
            heldBefore = null;
        }
        // A load without a Play stops nothing that was playing, so no late stop of it is anyone's to judge.
        armed = took && played && !started && endsIn == null;
        awaited = took ? null : asked;
    }

    /** Whether this address is the one our load replaced. A report of any other ends that. */
    private boolean stale(String uri) {
        if (replaced == null || uri == null) {
            return false;
        }
        if (RelayUris.sameMedia(replaced, uri)) {
            return true;
        }
        replaced = null;
        return false;
    }

    /** The stamp of a load that is about to be sent. */
    synchronized void loading(Mark at) {
        before = loaded;
        loaded = at;
        heldBefore = new Addresses(replaced, asked, awaited);
    }

    /**
     * The last stamp was of a load that never went out: the speaker holds what it held, so a report of that address is
     * of now, and nothing is on its way to it.
     */
    synchronized void unload() {
        loaded = before;
        if (heldBefore != null) {
            replaced = heldBefore.replaced();
            asked = heldBefore.asked();
            awaited = heldBefore.awaited();
            known = known == null ? knownBefore : known;
            heldBefore = null;
        }
    }

    /** The stamp of the last load. */
    synchronized Mark loaded() {
        return loaded;
    }

    /** Whether the room has been seen playing or paused since. */
    synchronized boolean seenSince(Mark since) {
        return seen != null && seen.seq() > since.seq();
    }
}
