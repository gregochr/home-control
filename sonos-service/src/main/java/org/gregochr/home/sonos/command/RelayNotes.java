package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.util.Set;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayDirectory;

/** Turns what a speaker was seen to do into the record of intents (docs/STEP-11.md 3.5). */
final class RelayNotes {

    private final RelayRooms rooms;
    private final CommandCounts counts;
    private final RelayDirectory directory;

    RelayNotes(RelayRooms rooms, CommandCounts counts, RelayDirectory directory) {
        this.rooms = rooms;
        this.counts = counts;
        this.directory = directory;
    }

    /**
     * Writes into the record of intents what a speaker was seen to do. Only a coordinator's stop or start is anyone's
     * doing: a member's is the grouping's.
     */
    void heard(PlayerId player, TransportState now, SpeakerHistory.Change change, Mark at) {
        if (change == SpeakerHistory.Change.STALE || !counts.leads(player)) {
            return;
        }
        if (change == SpeakerHistory.Change.DOUBTED && neverGotIt(player, at)) {
            // Ours either way, so there is nothing to read the speaker for.
            rooms.of(player).speaker.judged(at);
        } else if (change == SpeakerHistory.Change.STOPPED) {
            if (!neverGotIt(player, at)) {
                counts.appStopped(player, at);
            }
        } else if (change == SpeakerHistory.Change.STARTED) {
            rooms.of(player).speaker.follows().ifPresent(quiet -> counts.appStarted(player, quiet, at));
        }
        if (now == TransportState.PLAYING) {
            counts.seenPlaying(player);
        }
    }

    /**
     * Whether a move's connection check is open and no speaker has connected to its station since: a stop is then our
     * failed move, not anyone's doing. A connection that may be another room's counts as this room's, to be quiet.
     */
    private boolean neverGotIt(PlayerId coordinator, Mark stop) {
        RelayRoom room = rooms.of(coordinator);
        var check = room.check;
        if (check == null || check.pressed() || room.heardSince(check) || check.over(stop)) {
            return false;
        }
        return !anyConnected(check);
    }

    /** Whether a speaker has connected since the move, to the station it was given or to the one served now. */
    private boolean anyConnected(RelayRoom.Check check) {
        Set<InetAddress> speakers = counts.speakers();
        return Stream.concat(Stream.of(check.station()), directory.served(check.key()).stream())
            .anyMatch(station -> speakers.stream()
                .anyMatch(speaker -> station.connectedSince(speaker, check.since())));
    }
}
