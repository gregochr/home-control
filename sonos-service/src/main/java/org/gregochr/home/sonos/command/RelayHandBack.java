package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Giving rooms their favourite back: at start-up, rooms left holding a relay address by a run that crashed, and at
 * shutdown, every room playing the relay (docs/STEP-11.md 3.5). Both work with the relay switched off.
 */
final class RelayHandBack {

    /** How often a left-over room is tried, and how long apart. */
    static final int ATTEMPTS = 5;
    static final Duration AGAIN = Duration.ofSeconds(5);

    private static final Logger LOG = LoggerFactory.getLogger(RelayHandBack.class);
    private static final Set<TransportState> ANY = EnumSet.allOf(TransportState.class);
    private static final Set<TransportState> HEARD = Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);
    /** What a room that was playing when first heard of may have come to since its relay died. */
    private static final Set<TransportState> WAS_PLAYING =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING, TransportState.STOPPED);

    /** How a left-over room has been tried. */
    private record Tries(int made, Deadline next) {
    }

    private final RelayObserver observer;
    private final RelayReloads reloads;
    private final RelayPlays plays;
    private final CommandCounts counts;
    private final SonosTransport transport;
    private final LongSupplier ticker;
    private final Map<PlayerId, Tries> tries = new ConcurrentHashMap<>();

    RelayHandBack(RelayObserver observer, RelayReloads reloads, RelayPlays plays, CommandCounts counts,
                  SonosTransport transport, LongSupplier ticker) {
        this.observer = observer;
        this.reloads = reloads;
        this.plays = plays;
        this.counts = counts;
        this.transport = transport;
        this.ticker = ticker;
    }

    /** Gives left-over rooms their favourite, once the favourites are loaded. */
    void recover() {
        if (!reloads.favouritesListed()) {
            return;
        }
        observer.leftOver().forEach(this::recover);
    }

    private void recover(PlayerId player) {
        Tries before = tries.getOrDefault(player, new Tries(0, Deadline.after(ticker, Duration.ZERO)));
        if (reloads.busy(player) || !before.next().hasPassed()) {
            return;
        }
        var favourite = RelayUris.favouriteId(observer.mediaOf(player)).flatMap(reloads::target);
        if (favourite.isEmpty()) {
            LOG.debug("A left-over relay address names no favourite that is listed");
            observer.cleared(player);
            return;
        }
        // A room given up on stays left over, so that nothing else reloads it either, until its media changes.
        if (before.made() >= ATTEMPTS) {
            return;
        }
        tries.put(player, new Tries(before.made() + 1, Deadline.after(ticker, AGAIN)));
        // A room is started again only if it was playing and nobody has commanded it since the service started.
        boolean untouched = counts.uncommanded(player);
        Set<TransportState> playIn = untouched && observer.firstPlaying(player) ? WAS_PLAYING : HEARD;
        reloads.send(player, favourite.get(), RelayReloads.Move.toStation(ANY, playIn), counts.unchanged(player),
            result -> {
                if (result == ReloadSpec.Result.SENT) {
                    observer.cleared(player);
                }
            });
    }

    /**
     * Gives every room on the relay its favourite, and waits for the reloads, for at most {@code patience} in all.
     * A room that was not playing stays so.
     */
    void handBack(Duration patience) throws InterruptedException {
        Deadline until = Deadline.after(ticker, patience);
        List<CommandId> queued = new ArrayList<>();
        onRelay().forEach((coordinator, favouriteId) -> reloads.target(favouriteId)
            .flatMap(favourite -> reloads.send(coordinator, favourite, RelayReloads.Move.toStation(ANY, HEARD),
                counts.unchanged(coordinator), result -> { }))
            .ifPresent(queued::add));
        for (CommandId id : queued) {
            reloads.await(id, until.remaining());
        }
    }

    /** The coordinators holding a relay address, or given one a moment ago, with the favourite of each. */
    private Map<PlayerId, String> onRelay() {
        Map<PlayerId, String> found = new LinkedHashMap<>();
        plays.relayed().forEach(coordinator -> plays.intent(coordinator)
            .ifPresent(intent -> found.put(coordinator, intent.favouriteId())));
        transport.topology().ifPresent(topology -> topology.groups().stream().map(Group::coordinator)
            .filter(java.util.Objects::nonNull)
            .forEach(coordinator -> RelayUris.favouriteId(observer.mediaOf(coordinator))
                .ifPresent(favouriteId -> found.put(coordinator, favouriteId))));
        return found;
    }
}
