package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.room.RelayDirectory;

/** Turns what a speaker was seen to do into the record of intents (docs/STEP-11.md 3.5). */
final class RelayNotes {

    private final RelayRooms rooms;
    private final CommandCounts counts;
    private final RelayDirectory directory;
    /** Which player led each player in the groups last seen. */
    private final Map<PlayerId, PlayerId> led = new ConcurrentHashMap<>();
    /** Whether a command has still to run; set by the supervisor, which has the queues. */
    volatile Predicate<CommandId> unfinished = id -> false;
    /** Told of speakers lost to us; set by the supervisor. */
    volatile RelayOutages outages;

    RelayNotes(RelayRooms rooms, CommandCounts counts, RelayDirectory directory) {
        this.rooms = rooms;
        this.counts = counts;
        this.directory = directory;
    }

    /** A direct read is about to be noted. */
    void beforeRead(PlayerId coordinator, TransportState state) {
        if (outages != null) {
            outages.before(coordinator, state);
        }
    }

    /** A direct read has been noted. */
    void afterRead(PlayerId coordinator, TransportState state, String uri, Mark at) {
        if (outages != null) {
            outages.read(coordinator, state, uri, at);
        }
    }

    /**
     * Writes into the record of intents what a speaker was seen to do. Only a coordinator's stop or start is anyone's
     * doing: a member's is the grouping's.
     */
    void heard(PlayerId player, TransportState now, SpeakerHistory.Change change, Mark at) {
        if (change == SpeakerHistory.Change.STALE || !counts.leads(player)) {
            return;
        }
        if (change == SpeakerHistory.Change.DOUBTED && (neverGotIt(player) || counts.absent(player))) {
            // Ours either way, or of a speaker that is out of reach: there is nothing to read it for.
            rooms.of(player).speaker.judged(at);
        } else if (change == SpeakerHistory.Change.STOPPED) {
            if (!neverGotIt(player) && !counts.absent(player)) {
                counts.appStopped(player, at);
            }
        } else if (change == SpeakerHistory.Change.PLAYING) {
            counts.playing(player, rooms.of(player).speaker.playing(at, counts.pending(player, unfinished)));
        }
    }

    /** A direct read found the coordinator playing what it holds: that is heard, as a report would be. */
    void readPlaying(PlayerId coordinator, String uri) {
        RelayRoom room = rooms.of(coordinator);
        room.speaker.readPlaying(counts.mark(), uri);
        RelayUris.key(room.media).ifPresent(key -> room.heard(key, counts.mark()));
    }

    /**
     * The groups are these now. A room that has joined one takes its record. A coordinator that was already reported
     * playing when it came to lead ends a stop seen in the app, which was the grouping's and not the room's.
     */
    void regrouped(Topology topology) {
        // One in no group any more is out of reach, as one that says it is offline.
        Set<PlayerId> seen = topology.groups().stream().flatMap(group -> group.members().stream())
            .collect(Collectors.toSet());
        led.keySet().stream().filter(player -> !seen.contains(player)).forEach(player -> {
            if (outages != null && player.equals(led.get(player))) {
                outages.unreachable(player);
            }
            rooms.of(player).speaker.unknown();
        });
        for (Group group : topology.groups()) {
            PlayerId coordinator = group.coordinator();
            for (PlayerId member : group.members()) {
                PlayerId before = led.put(member, coordinator);
                if (before != null && !member.equals(coordinator) && !before.equals(coordinator)) {
                    counts.joined(member, coordinator);
                }
            }
            rooms.of(coordinator).speaker.stillPlaying().ifPresent(at -> counts.playing(coordinator,
                new Intents.Playing(at, false, 0, 0, false, 0)));
        }
    }

    /**
     * Whether a move's connection check is open and no speaker has connected to its station since: a stop is then our
     * failed move, not anyone's doing. A connection that may be another room's counts as this room's, to be quiet.
     */
    private boolean neverGotIt(PlayerId coordinator) {
        RelayRoom room = rooms.of(coordinator);
        var check = room.check;
        if (check == null || check.pressed() || room.heardSince(check)) {
            return false;
        }
        return !directory.anyConnected(check.station(), check.key(), counts.speakers(), check.since());
    }
}
