package org.gregochr.home.sonos.upnp.link;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * Asks the anchor for what is the household's and no one player's, the grouping and the favourites (ADR-0045), beyond
 * the asking {@link LinkReactions} does at each change of the anchor's own status: whenever another player has become
 * the anchor, whichever player's change made it so, and, without events, once for each loss that no read is yet
 * waiting to make up. It never asks again for what the same change has asked for, since a second ask for a read that
 * is running is another read. Only the hub's thread uses it.
 */
final class HouseholdReads {

    private static final List<EventService> HOUSEHOLD = List.of(EventService.ZONE_GROUP_TOPOLOGY,
        EventService.CONTENT_DIRECTORY);

    private final Sources sources;
    private final Predicate<LinkKey> waiting;
    private final Consumer<LinkKey> reads;
    /** The losses each source had when it was last asked for. */
    private final Map<EventService, Long> asked = new EnumMap<>(EventService.class);
    private PlayerId anchor;

    HouseholdReads(Sources sources, Predicate<LinkKey> waiting, Consumer<LinkKey> reads) {
        this.sources = sources;
        this.waiting = waiting;
        this.reads = reads;
    }

    /** Takes the anchor as it is after a change, or none. */
    void of(Optional<PlayerId> now) {
        of(now, Set.of());
    }

    /** The same, when this change has already asked for some of the reads: they count as asked for here. */
    void of(Optional<PlayerId> now, Set<LinkKey> justAsked) {
        boolean moved = !Objects.equals(now.orElse(null), anchor);
        anchor = now.orElse(null);
        now.ifPresent(player -> HOUSEHOLD.stream().map(service -> new LinkKey(player, service))
            .filter(key -> justAsked.contains(key) || moved || lostUnasked(key))
            .forEach(key -> {
                asked.put(key.service(), sources.losses(key));
                if (!justAsked.contains(key)) {
                    reads.accept(key);
                }
            }));
    }

    /** With events a new subscription and a failed read see to a loss; without them only this and the sweep do. */
    private boolean lostUnasked(LinkKey key) {
        return sources.awaitsARead(key) && sources.losses(key) != asked.getOrDefault(key.service(), 0L)
            && !waiting.test(key);
    }
}
