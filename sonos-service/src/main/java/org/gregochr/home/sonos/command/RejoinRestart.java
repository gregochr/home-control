package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The supervisor's half of the rule for a room stopped by a speaker rejoining its pair (docs/STEP-11.md section 11):
 * each tick it notes what the speakers play on the relay and whether a ramp covers them, judges each claim, and queues
 * the restart. A restart has its own debt, apart from the "owed" of 3.5.
 */
final class RejoinRestart {

    /** How far from the topology the speaker's connection may have ended, and how long after its last sighting. */
    static final Duration NEAR = Duration.ofSeconds(10);
    /** How long before the stop a ramp still keeps the room alone. */
    static final Duration RAMP_BEFORE = Duration.ofSeconds(60);
    /** How long the pair must have been the same. */
    static final Duration SETTLE = Duration.ofSeconds(3);
    /** The wait between one restart that did not happen and the next. */
    static final Duration AGAIN = Duration.ofSeconds(5);
    static final int TRIES = 5;
    /** The most restarts of a room in an hour. */
    static final int AN_HOUR = 3;

    private static final Logger LOG = LoggerFactory.getLogger(RejoinRestart.class);
    private static final Set<TransportState> STOPPED = Set.of(TransportState.STOPPED, TransportState.NO_MEDIA);
    private static final Set<EndReason> DROPPED = Set.of(EndReason.CLIENT_CLOSED, EndReason.WRITE_STUCK);

    private final RejoinWatch watch;
    private final RejoinClaim.World world;
    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final Executor judges;
    /** When a ramp was last seen to cover a speaker; kept when its notes are dropped, to be on the safe side. */
    private final Map<PlayerId, Long> ramped = new ConcurrentHashMap<>();
    /** The restarts of each room within the last hour; written by the tick alone or a judge of that room. */
    private final Map<ResourceKey, Deque<Deadline>> restarts = new ConcurrentHashMap<>();

    RejoinRestart(RejoinWatch watch, RejoinClaim.World world, RelayDirectory directory, RelayPlays plays,
                  RelayReloads reloads, Executor judges) {
        this.watch = watch;
        this.world = world;
        this.directory = directory;
        this.plays = plays;
        this.reloads = reloads;
        this.judges = judges;
    }

    void tick() {
        watch.notes().forEach(this::sample);
        watch.claims().forEach((now, claim) -> {
            decide(claim);
            if (claim.over()) {
                watch.claims().remove(now, claim);
            }
        });
    }

    /** Notes what a playing speaker plays on the relay, and whether a ramp covers it: a ramp leaves no trace. */
    private void sample(PlayerId player, RejoinWatch.Note note) {
        if (note.transport != TransportState.PLAYING) {
            return;
        }
        if (reloads.rampCovers(List.of(player))) {
            ramped.put(player, world.ticker().getAsLong());
        }
        RelayRoom room = plays.rooms().of(player);
        RelayRoom.Intent intent = room.intent;
        Optional<RelayKey> key = RelayUris.key(room.media);
        if (intent == null
                || !key.map(RelayKey::favouriteId).equals(Optional.of(intent.favouriteId()))) {
            return;
        }
        OptionalLong play = world.counts().playNumber(player, intent.favouriteId());
        Optional<RelayStation> station = room.stationGivenFor(key.get()).or(() -> directory.served(key.get()));
        Optional<Catalogue.RoomEntry> entry = reloads.roomOf(player);
        note.sample = play.isPresent() && station.isPresent() && entry.isPresent()
            ? new RejoinSample(intent.favouriteId(), intent.uri(), key.get(), station.get(), play.getAsLong(),
                entry.get().key(), world.ticker().getAsLong())
            : null;
    }

    private void decide(RejoinClaim claim) {
        if (claim.over()) {
            return;
        }
        String broken = claim.broken();
        if (broken != null) {
            claim.refuse(broken);
            return;
        }
        if (claim.ended == null && !judgeEnding(claim)) {
            return;
        }
        PlayerId now = claim.origin().now();
        Optional<Catalogue.RoomEntry> entry = reloads.roomOf(now);
        if (entry.isEmpty()) {
            return;
        }
        if (!entry.get().key().equals(claim.origin().sample().room())) {
            claim.refuse("another-room");
        } else if (reloads.rampCovers(List.of(now))) {
            claim.refuse("ramp");
        } else if (!claim.counted && recent(entry.get().key()) >= AN_HOUR) {
            claim.refuse("too-often");
        } else if (claim.settled(SETTLE) && world.transport().status(now).online()) {
            attempt(claim);
        }
    }

    /**
     * Finds how the old speaker's connection to the relay ended. It may be heard of after the topology, so nothing is
     * concluded from its absence until {@link #NEAR} has passed.
     */
    private boolean judgeEnding(RejoinClaim claim) {
        RejoinClaim.Origin origin = claim.origin();
        RejoinSample sample = origin.sample();
        boolean waited = world.ticker().getAsLong() - origin.reformed() > NEAR.toNanos();
        List<RelayStation> stations = Stream.concat(Stream.of(sample.station()),
            directory.served(sample.key()).stream()).distinct().toList();
        Optional<Ending> ending = stations.stream().flatMap(station -> station.endings().stream())
            .filter(found -> found.from().equals(origin.address())
                && found.tick() - origin.reformed() >= -NEAR.toNanos())
            .max(Comparator.comparingLong(found -> found.tick() - origin.reformed()));
        boolean listening = stations.stream().anyMatch(station -> station.listeningFrom().contains(origin.address()));
        if (ending.isEmpty() || listening) {
            if (waited) {
                claim.refuse("connection-not-ended");
            }
            return false;
        }
        String refusal = refusal(origin, ending.get());
        if (refusal != null) {
            claim.refuse(refusal);
            return false;
        }
        claim.ended = ending.get().tick();
        return true;
    }

    private String refusal(RejoinClaim.Origin origin, Ending ending) {
        long at = ending.tick();
        if (at - origin.reformed() > NEAR.toNanos()) {
            return "connection-ended-later";
        }
        if (!DROPPED.contains(ending.reason())) {
            return "connection-ended-otherwise";
        }
        if (at - origin.sample().at() > NEAR.toNanos()) {
            return "not-playing";
        }
        Long ramp = ramped.get(origin.old());
        return ramp != null && at - ramp <= RAMP_BEFORE.toNanos() ? "ramp" : null;
    }

    private int recent(ResourceKey room) {
        Deque<Deadline> found = restarts.computeIfAbsent(room, key -> new ArrayDeque<>());
        synchronized (found) {
            found.removeIf(Deadline::hasPassed);
            return found.size();
        }
    }

    private void attempt(RejoinClaim claim) {
        RelayRoom room = plays.rooms().of(claim.origin().now());
        if (claim.tries.get() >= TRIES) {
            LOG.warn("A room stopped by a speaker rejoining could not be started again after {} tries", TRIES);
            claim.refuse("gave-up");
            return;
        }
        if (world.ticker().getAsLong() - claim.notBefore < 0 || room.busy() || !room.startWork()) {
            return;
        }
        claim.notBefore = world.ticker().getAsLong() + AGAIN.toNanos();
        RejoinSample sample = claim.origin().sample();
        if (!claim.counted) {
            // The new room takes over what the old speaker was played, before anything is sent.
            room.inherit(new RelayRoom.Intent(sample.favouriteId(), sample.uri(), true, false),
                new RelayRoom.Given(sample.key(), sample.station()), claim::holds);
        }
        Optional<RelayDirectory.Known> known = room.mayMove() ? known(sample) : Optional.empty();
        if (known.isEmpty()) {
            try {
                toStation(claim);
            } finally {
                room.endWork();
            }
            return;
        }
        judges.execute(() -> {
            try {
                toRelay(claim, known.get());
            } finally {
                room.endWork();
            }
        });
    }

    /** The station being served for the version that was played, if it still is. */
    private Optional<RelayDirectory.Known> known(RejoinSample sample) {
        return directory.offer(sample.favouriteId())
            .filter(found -> RelayKey.of(sample.favouriteId(), found.favouriteUri()).equals(sample.key()));
    }

    private void toRelay(RejoinClaim claim, RelayDirectory.Known known) {
        RejoinSample sample = claim.origin().sample();
        long since = world.ticker().getAsLong();
        Optional<ReloadSpec.Target> target = reloads.target(sample.favouriteId())
            .filter(found -> found.uri().equals(known.favouriteUri()));
        boolean audio = known.station().awaitAudio(Deadline.after(world.ticker(), RelayPlays.AUDIO_WAIT));
        if (!audio) {
            plays.noAudioInTime(sample.favouriteId(), known);
        }
        if (!claim.holds()) {
            return;
        }
        if (!audio || target.isEmpty()) {
            toStation(claim);
            return;
        }
        PlayerId now = claim.origin().now();
        // Taken before the send: a command from here on takes away the right to start the room if it never connects.
        var unchanged = world.counts().unchanged(now);
        send(claim, target.get(), new ReloadSpec.Move(known.relayUri(), STOPPED, STOPPED, false, claim), () -> {
            plays.movedToRelay(now, target.get().key(), known.station());
            plays.check(now, target.get().key(), known.station(), since, unchanged);
        });
    }

    private void toStation(RejoinClaim claim) {
        ReloadSpec.Target target = reloads.stationTarget(claim.origin().sample().key());
        if (target.uri() == null) {
            claim.refuse("favourite-gone");
            return;
        }
        send(claim, target, new ReloadSpec.Move(null, STOPPED, STOPPED, false, claim), () -> { });
    }

    private void send(RejoinClaim claim, ReloadSpec.Target target, ReloadSpec.Move move, Runnable moved) {
        Optional<CommandId> queued = reloads.send(claim.origin().now(), target, move, claim::holds, result -> {
            switch (result) {
                case SENT -> {
                    moved.run();
                    started(claim);
                }
                // The station was loaded, or a pause found: nothing more is this claim's to do.
                case FELL_BACK -> started(claim);
                case MOVED_ON -> claim.refuse("no-longer-stopped");
                case RAMP -> claim.refuse("ramp");
                case SKIPPED, FAILED, OWED -> claim.notBefore = world.ticker().getAsLong() + AGAIN.toNanos();
            }
        });
        if (queued.isPresent()) {
            claim.tries.incrementAndGet();
            count(claim);
        }
    }

    private static void started(RejoinClaim claim) {
        claim.spend();
        LOG.info("A room stopped by a speaker rejoining its pair was started again room={}",
            claim.origin().sample().room().value());
    }

    /** The first restart queued for a claim counts towards the limit; the third in an hour is warned of. */
    private void count(RejoinClaim claim) {
        if (claim.counted) {
            return;
        }
        claim.counted = true;
        ResourceKey room = claim.origin().sample().room();
        Deque<Deadline> found = restarts.computeIfAbsent(room, key -> new ArrayDeque<>());
        synchronized (found) {
            found.add(Deadline.after(world.ticker(), Duration.ofHours(1)));
            if (found.size() >= AN_HOUR) {
                LOG.warn("A speaker of a room keeps leaving: it has been started again {} times in an hour room={}",
                    found.size(), room.value());
            }
        }
    }
}
