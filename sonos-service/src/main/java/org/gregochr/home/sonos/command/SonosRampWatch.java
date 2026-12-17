package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Judges what a room reports while a volume ramp runs (docs/STEP-9.md 2.4). The service wires {@link #onReport} in as
 * the platform's watch; this class is not that interface itself, because only the wiring package may name it.
 *
 * <p>Any stop cancels the ramp {@code paused} (owner, 2026-12-16), in exactly two cases:
 * <ul>
 *   <li>the room's reported {@code playback} <em>changes</em> from {@code PLAYING} to anything else: a pause, a stop,
 *       a lost stream or the queue running out;
 *   <li>the coordinator's loaded media changes while the room keeps {@code PLAYING}: a different stream or track list
 *       was started. {@code source} alone cannot tell, because radio to radio keeps it {@code radio}.
 * </ul>
 * A state alone never cancels: a ramp installed while the stream is {@code TRANSITIONING} or {@code STOPPED} that then
 * reaches {@code PLAYING} goes on. A ramp's own pause at its end is not a report the watch is asked about, because
 * the platform does not ask in the ending phases.
 *
 * <p>Otherwise a volume outside what the ramp has been writing is a change from outside, and the ramp rebases to it,
 * except on a member that holds a live mark, whose nudge brings the rebase itself (a late report carrying a level from
 * before the nudge would outrank it).
 */
public final class SonosRampWatch {

    private static final String PLAYING = TransportState.PLAYING.name();

    private final RoomStates states;
    private final LongSupplier ticker;
    private final long markLifeNanos;

    /**
     * Creates the watch.
     *
     * @param states the assembler, to find a room by the id a state carries, and its cap
     * @param ticker the monotonic ticker
     * @param markLifeNanos how long a nudge's mark lives
     */
    public SonosRampWatch(RoomStates states, LongSupplier ticker, long markLifeNanos) {
        this.states = states;
        this.ticker = ticker;
        this.markLifeNanos = markLifeNanos;
    }

    /**
     * Judges a report.
     *
     * @param previous what the room reported before, or null
     * @param reported what it reports now
     * @param ramp the ramp, as published
     * @return what to do
     */
    public WatchResult onReport(Object previous, Object reported, RampView ramp) {
        if (!(previous instanceof RoomState before) || !(reported instanceof RoomState after)) {
            return WatchResult.NONE;
        }
        if (stopped(before, after)) {
            return new WatchResult.Cancel(CancelReason.PAUSED);
        }
        Optional<Catalogue.RoomEntry> room = states.catalogue().rooms().stream()
            .filter(entry -> entry.id().equals(after.id())).findFirst();
        if (room.isEmpty() || after.volume() == null || Boolean.TRUE.equals(after.fixedVolume())) {
            return WatchResult.NONE;
        }
        return judgeVolume(after.volume(), room.get(), ramp);
    }

    private static boolean stopped(RoomState before, RoomState after) {
        boolean wasPlaying = PLAYING.equals(before.playback());
        if (wasPlaying && after.playback() != null && !PLAYING.equals(after.playback())) {
            return true;
        }
        return wasPlaying && PLAYING.equals(after.playback()) && before.mediaKey() != null
            && after.mediaKey() != null && !before.mediaKey().equals(after.mediaKey());
    }

    private WatchResult judgeVolume(int volume, Catalogue.RoomEntry room, RampView ramp) {
        int cap = room.volumeCap();
        double low = Math.min(Math.min(ramp.prevAim(), ramp.aim()), cap);
        double high = Math.min(Math.max(ramp.prevAim(), ramp.aim()), cap);
        if (volume >= Math.floor(low) && volume <= Math.ceil(high)) {
            return WatchResult.OBSERVED;
        }
        boolean member = !room.resource().equals(ramp.resource());
        if (member && ramp.liveMark(room.resource(), ticker.getAsLong(), markLifeNanos)) {
            return WatchResult.NONE;
        }
        return new WatchResult.Rebase(volume);
    }
}
