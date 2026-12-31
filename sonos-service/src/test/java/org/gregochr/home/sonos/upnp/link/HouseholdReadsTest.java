package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** When the anchor is asked for the grouping and the favourites, and when it is not. */
class HouseholdReadsTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final LinkKey ZONES = new LinkKey(ONE, EventService.ZONE_GROUP_TOPOLOGY);
    private static final LinkKey FAVOURITES = new LinkKey(ONE, EventService.CONTENT_DIRECTORY);

    private final List<LinkKey> reads = new ArrayList<>();
    private final Sources sources = new Sources(new ListenerHub(Runnable::run), new TopologyCache(topology -> { }));
    private final HouseholdReads household = new HouseholdReads(sources, key -> false, reads::add);

    @Test
    void anAnchorThatStaysWithNothingLostIsNotAskedAgain() {
        household.of(Optional.of(ONE));
        assertThat(reads).containsExactly(ZONES, FAVOURITES);

        household.of(Optional.of(ONE));

        assertThat(reads).hasSize(2);
    }

    @Test
    void whatTheSameChangeHasAskedForIsNotAskedAgain() {
        household.of(Optional.of(ONE), Set.of(ZONES));

        assertThat(reads).containsExactly(FAVOURITES);
    }

    /** A change that asks for a read itself has asked for what was lost by then, a retry still waiting or not. */
    @Test
    void whatTheSameChangeHasAskedForIsNotAskedAgainOnceARetryIsDone() {
        AtomicBoolean retryWaiting = new AtomicBoolean();
        HouseholdReads retrying = new HouseholdReads(sources, key -> retryWaiting.get(), reads::add);
        retrying.of(Optional.of(ONE));
        sources.lost(ZONES);
        retryWaiting.set(true);
        retrying.of(Optional.of(ONE), Set.of(ZONES));
        retryWaiting.set(false);
        reads.clear();

        retrying.of(Optional.of(ONE));

        assertThat(reads).isEmpty();
    }
}
