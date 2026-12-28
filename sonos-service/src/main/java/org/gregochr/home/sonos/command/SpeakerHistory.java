package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.Set;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;

/**
 * What one speaker has been known to do, told apart from what our own loads did to it: when it was last seen playing
 * or paused, when someone else stopped it, and what address our load replaced (docs/STEP-11.md 3.5).
 */
final class SpeakerHistory {

    private static final Set<TransportState> MOVING =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);
    private static final Set<TransportState> SEEN = Set.of(TransportState.PLAYING, TransportState.PAUSED);

    /** When the room was last reported or found playing or paused. */
    private Mark seen;
    private Mark loaded = new Mark(0, 0);
    /** The stamp before that one. */
    private Mark before = loaded;
    /** What the speaker was last known to do, by a report or a read; null when nobody knows. */
    private TransportState known;
    /** The last change into stopped that was not our own doing. */
    private Mark appStop;
    /** Whether a load of our own is under way, and what a read at its end found. */
    private boolean underLoad;
    private TransportState endsIn;
    /** The address the last load replaces, while the speaker may still show it. */
    private String replaced;
    /** Whether what was last known was of that address. */
    private boolean knownOld;

    /**
     * A speaker reported its state, holding {@code uri}. A change into stopped, from playing or opening, that is not
     * our own load's, is someone's silence: it is kept with its stamp. Stopped after a state nobody knows, and stopped
     * again, is not.
     *
     * @return whether the report is of what our load replaced, so it says nothing of what was loaded
     */
    synchronized boolean observed(TransportState state, Mark at, String uri) {
        boolean old = stale(uri);
        if (underLoad && state == TransportState.STOPPED) {
            return old;
        }
        if (state == TransportState.STOPPED && known != null && MOVING.contains(known)) {
            appStop = at;
        }
        note(state, at, old);
        return old;
    }

    /** A direct read found the room so, holding {@code uri}. During our own load it is only what the load ends with. */
    synchronized void found(TransportState state, Mark at, String uri) {
        if (!underLoad) {
            observed(state, at, uri);
            return;
        }
        endsIn = state;
        note(state, at, stale(uri));
    }

    private void note(TransportState state, Mark at, boolean old) {
        known = state;
        knownOld = old;
        if (!old && SEEN.contains(state)) {
            seen = at;
        }
    }

    /** Nothing is known of what the speaker does: it could not be reached. */
    synchronized void unknown() {
        known = null;
    }

    /**
     * Our own load of {@code target} (null if the address is not known) is about to go out: what the speaker does
     * until it ends is our doing, and a report that still shows the address it replaces is of what was there before.
     */
    synchronized void begin(String target, String media) {
        underLoad = true;
        known = null;
        endsIn = null;
        replaced = target == null || media == null || RelayUris.sameMedia(media, target) ? null : media;
    }

    /** The load has ended. */
    synchronized void end(boolean took) {
        underLoad = false;
        if (took && knownOld) {
            // What was last heard is of before a load the speaker holds: its own stop may still be on the way.
            known = null;
        }
        if (endsIn == TransportState.STOPPED) {
            known = endsIn;
        }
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
    }

    /** The last stamp was of a load that never went out. */
    synchronized void unload() {
        loaded = before;
    }

    /** The stamp of the last load. */
    synchronized Mark loaded() {
        return loaded;
    }

    /** The last time someone else was seen to stop the room, after the mark numbered {@code after}. */
    synchronized Optional<Mark> stoppedByAnother(long after) {
        return Optional.ofNullable(appStop).filter(at -> at.seq() > after);
    }

    /** Whether the room has been seen playing or paused since. */
    synchronized boolean seenSince(Mark since) {
        return seen != null && seen.seq() > since.seq();
    }
}
