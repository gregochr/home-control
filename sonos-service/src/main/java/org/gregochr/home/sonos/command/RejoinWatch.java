package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.NonRoom;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Notes what the speakers report and how the household is arranged, and makes a claim when a stereo pair re-forms
 * around the speaker that was playing alone (docs/STEP-11.md section 11). It only takes notes: {@link RejoinRestart}
 * decides on the supervisor's tick. What is noted of a player is dropped when it stops being a room or goes offline.
 */
final class RejoinWatch {

    private static final Logger LOG = LoggerFactory.getLogger(RejoinWatch.class);
    /** A follower's address: what a bonded speaker shows of the speaker it follows. */
    private static final String FOLLOWS = "x-rincon:";

    /** What is noted of a player. The tick writes the sample into the note it read, so a dropped note stays so. */
    static final class Note {
        volatile TransportState transport;
        volatile Integer volume;
        volatile Boolean muted;
        volatile RejoinSample sample;
    }

    private final RejoinClaim.World world;
    /** Asks for a look once the pair has had time to settle; it only schedules. */
    private final Runnable settle;
    private final Map<PlayerId, Note> notes = new ConcurrentHashMap<>();
    /** By the player that is the room now. */
    private final Map<PlayerId, RejoinClaim> claims = new ConcurrentHashMap<>();
    /** Written only by the listener's thread. */
    private volatile Topology last;

    RejoinWatch(RejoinClaim.World world, Runnable settle) {
        this.world = world;
        this.settle = settle;
    }

    Map<PlayerId, Note> notes() {
        return notes;
    }

    Map<PlayerId, RejoinClaim> claims() {
        return claims;
    }

    void topology(Topology next) {
        Topology previous = last;
        if (previous != null && next.readSeq() < previous.readSeq()) {
            return;
        }
        last = next;
        claims.forEach((now, claim) -> {
            if (claim.observe(RejoinClaim.Shape.of(next, now))) {
                settle.run();
            }
        });
        // The first topology since start-up proves nothing.
        if (previous != null) {
            previous.players().forEach(player -> hidden(previous, next, player));
        }
        Set<PlayerId> rooms = next.players().stream().map(Player::id).collect(Collectors.toSet());
        notes.keySet().retainAll(rooms);
    }

    /** A room of the last topology that is now a hidden member of another: perhaps its pair has re-formed. */
    private void hidden(Topology previous, Topology next, Player old) {
        Optional<PlayerId> now = next.nonRooms().stream()
            .filter(other -> other.id().equals(old.id()))
            .map(NonRoom::coordinator).filter(Objects::nonNull).findFirst();
        now.ifPresent(coordinator -> rejoined(previous, next, old, coordinator));
    }

    private void rejoined(Topology previous, Topology next, Player old, PlayerId now) {
        Note note = notes.get(old.id());
        RejoinClaim.Shape shape = RejoinClaim.Shape.of(next, now);
        String refusal = refusal(previous, old.id(), now, shape, note);
        if (refusal != null) {
            refused(refusal);
            return;
        }
        OptionalLong play = played(old.id(), now, note.sample.key().favouriteId());
        if (play.isEmpty()) {
            refused("commanded");
            return;
        }
        claims.put(now, new RejoinClaim(new RejoinClaim.Origin(old.id(), now, note.sample, play.getAsLong(),
            old.address().getAddress(), note.volume, world.ticker().getAsLong()), world, shape));
        settle.run();
    }

    private static void refused(String reason) {
        LOG.info("A speaker rejoined its pair; its room is not started again reason={}", reason);
    }

    /**
     * The number of the latest play of the favourite that is still the last command counted for one of the two: the
     * speaker that carried on may have taken over during the music, and never been sent a command of its own.
     */
    private OptionalLong played(PlayerId old, PlayerId now, String favouriteId) {
        return Stream.of(old, now).map(player -> world.counts().playNumber(player, favouriteId))
            .flatMapToLong(OptionalLong::stream).max();
    }

    /** Why the change of topology is no re-forming of a pair around a speaker that was playing, or null. */
    private static String refusal(Topology previous, PlayerId old, PlayerId now, RejoinClaim.Shape shape,
                                  Note note) {
        boolean alone = previous.groupOf(old).equals(Optional.of(new Group(old, List.of(old))));
        if (!alone || previous.player(now).isPresent() || !shape.pairs(old, now)) {
            return "not-the-pair-alone";
        }
        if (note == null || note.sample == null) {
            return "not-playing-on-the-relay";
        }
        return !Boolean.FALSE.equals(note.muted) || note.volume == null ? "muted-or-unknown" : null;
    }

    void report(PlayerId player, PlayerReport report) {
        Note note = notes.computeIfAbsent(player, key -> new Note());
        if (report.muted() != null) {
            note.muted = report.muted();
        }
        if (report.volume() != null) {
            note.volume = report.volume();
        }
        String media = report.avTransportUri();
        TransportState state = report.transport();
        if (state != null) {
            note.transport = state;
        }
        // Someone paused, or chose something else: the speaker is no longer playing what was noted.
        if (state == TransportState.PAUSED || media != null && elsewhere(note.sample, media)) {
            note.sample = null;
        }
        RejoinClaim claim = claims.get(player);
        if (claim != null && state == TransportState.PLAYING) {
            claim.refuse("heard-playing");
        }
        claims.values().stream().filter(found -> found.origin().old().equals(player))
            .filter(found -> state == TransportState.PAUSED || media != null
                && elsewhere(found.origin().sample(), media))
            .forEach(found -> found.refuse("chose-something-else"));
    }

    private static boolean elsewhere(RejoinSample sample, String media) {
        if (sample == null || media.isEmpty() || media.startsWith(FOLLOWS)) {
            return false;
        }
        Optional<RelayKey> key = RelayUris.key(media);
        return !key.equals(Optional.of(sample.key()));
    }

    void status(PlayerId player) {
        if (!world.transport().status(player).online()) {
            notes.remove(player);
        }
    }
}
