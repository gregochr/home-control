package org.gregochr.home.sonos.command;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.WatchBand;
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
 * <p>Any stop cancels the ramp {@code paused} (owner, 2026-12-16), once the transport <em>settles</em> in
 * {@code PAUSED}, {@code STOPPED} or {@code NO_MEDIA} after the watch has seen the room play (a pause, a stop, a lost
 * stream or the
 * queue running out). {@code TRANSITIONING} alone is not a stop: a speaker reports it at every track change of a queue,
 * and a wind-down over a playlist must survive them. The other case is a different <em>source</em>: the coordinator's
 * loaded media (its {@code AVTransportURI}, or the source a queue was filled from, never the current track) changes
 * while the room plays, which a transition in between does not hide. {@code source} alone cannot tell, because radio
 * to radio keeps it {@code radio}.
 *
 * <p>A state alone never cancels: a ramp installed while the stream is {@code TRANSITIONING} or {@code STOPPED} that
 * then reaches {@code PLAYING} goes on, since the watch has not seen it play. A ramp's own pause at its end is not a
 * report the watch is asked about, because the platform does not ask in the ending phases.
 *
 * <p>Otherwise a volume outside what the ramp has been writing is a change from outside, and the ramp rebases to it,
 * except on a member that holds a live mark, whose nudge brings the rebase itself (a late report carrying a level from
 * before the nudge would outrank it).
 */
public final class SonosRampWatch {

    private static final String PLAYING = TransportState.PLAYING.name();
    private static final String TRANSITIONING = TransportState.TRANSITIONING.name();
    private static final Set<String> SETTLED = Set.of(TransportState.PAUSED.name(), TransportState.STOPPED.name(),
        TransportState.NO_MEDIA.name());
    private static final Set<String> STOPPED_BY_RELOAD =
        Set.of(TransportState.STOPPED.name(), TransportState.NO_MEDIA.name());
    /** How many (ramp, room) pairs the watch remembers having seen play; forgetting one is lenient. */
    private static final int REMEMBERED = 256;
    private static final String NO_KEY = "";

    private final RoomStates states;
    private final LongSupplier ticker;
    private final long markLifeNanos;
    private final RampStops stops;
    private final ReloadWindows reloads;
    private final Map<Key, String> played = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, String> eldest) {
            return size() > REMEMBERED;
        }
    };

    /** A room, as one ramp watches it. */
    private record Key(Object ramp, Object room) {
    }

    /**
     * Creates the watch.
     *
     * @param states the assembler, to find a room by the id a state carries, and its cap
     * @param ticker the monotonic ticker
     * @param markLifeNanos how long a nudge's mark lives
     * @param stops where a room seen stopped while its ramp is being paused is noted
     */
    public SonosRampWatch(RoomStates states, LongSupplier ticker, long markLifeNanos, RampStops stops) {
        this(states, ticker, markLifeNanos, stops, new ReloadWindows(ticker));
    }

    /**
     * Creates the watch, which ignores the stop a reload makes.
     *
     * @param states the assembler
     * @param ticker the monotonic ticker
     * @param markLifeNanos how long a nudge's mark lives
     * @param stops where a room seen stopped while its ramp is being paused is noted
     * @param reloads the rooms being reloaded just now
     */
    public SonosRampWatch(RoomStates states, LongSupplier ticker, long markLifeNanos, RampStops stops,
                          ReloadWindows reloads) {
        this.reloads = reloads;
        this.stops = stops;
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
        if (stopped(before, after, new Key(ramp.id(), after.id()))) {
            return new WatchResult.Cancel(CancelReason.PAUSED);
        }
        Optional<Catalogue.RoomEntry> room = states.catalogue().rooms().stream()
            .filter(entry -> entry.id().equals(after.id())).findFirst();
        if (room.isEmpty() || after.volume() == null || Boolean.TRUE.equals(after.fixedVolume())) {
            return WatchResult.NONE;
        }
        return judgeVolume(after.volume(), room.get(), ramp);
    }

    /**
     * Sees a report while the ramp's device is being paused at its end: a room that settles stopped is noted, so a
     * pause that is tried again leaves it be.
     *
     * @param reported what the room reports now
     * @param ramp the ramp, as published
     */
    public void onPausing(Object reported, RampView ramp) {
        if (reported instanceof RoomState after && after.playback() != null && SETTLED.contains(after.playback())
                && !reloading(after)) {
            stops.note(ramp.id());
        }
    }

    /**
     * Tells whether the room has stopped or changed source, and remembers whether and from what it has played. The
     * state is touched by the reports of one room at a time, but a pair of rooms may report together.
     */
    private boolean stopped(RoomState before, RoomState after, Key key) {
        String now = after.playback();
        if (now == null) {
            return false;
        }
        if (reloading(after)) {
            // The reload's own stop: what the room has played stays remembered.
            return false;
        }
        if (PLAYING.equals(now)) {
            reloads.playing(after.id());
        }
        synchronized (played) {
            String seen = remembered(before, key);
            if (SETTLED.contains(now)) {
                boolean wasPlaying = seen != null;
                played.remove(key);
                return wasPlaying;
            }
            if (PLAYING.equals(now)) {
                return playing(after, key, seen);
            }
            if (TRANSITIONING.equals(now) && seen != null) {
                played.put(key, seen);
            }
            return false;
        }
    }

    /** Whether the report is the stop of a reload under way; a pause is someone's own. */
    private boolean reloading(RoomState after) {
        return STOPPED_BY_RELOAD.contains(after.playback()) && reloads.stopping(after.id());
    }

    /** What the room last played from as the watch knows it ({@link #NO_KEY} if it played, from nothing known). */
    private String remembered(RoomState before, Key key) {
        String known = played.get(key);
        if (known != null) {
            return known;
        }
        return PLAYING.equals(before.playback()) ? orNone(before.mediaKey()) : null;
    }

    private boolean playing(RoomState after, Key key, String seen) {
        String afterKey = orNone(after.mediaKey());
        boolean changed = seen != null && !NO_KEY.equals(seen) && !NO_KEY.equals(afterKey) && !seen.equals(afterKey);
        if (changed) {
            played.remove(key);
            return true;
        }
        played.put(key, NO_KEY.equals(afterKey) && seen != null ? seen : afterKey);
        return false;
    }

    private static String orNone(String mediaKey) {
        return mediaKey == null ? NO_KEY : mediaKey;
    }

    private WatchResult judgeVolume(int volume, Catalogue.RoomEntry room, RampView ramp) {
        int cap = room.volumeCap();
        double low = Math.min(WatchBand.low(ramp.watching(), ticker.getAsLong()), cap);
        double high = Math.min(WatchBand.high(ramp.watching(), ticker.getAsLong()), cap);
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
