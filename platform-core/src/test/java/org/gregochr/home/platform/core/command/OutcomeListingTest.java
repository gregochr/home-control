package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;

/** The read-only listing behind {@code GET /v1/commands}. */
class OutcomeListingTest {

    private static final ResourceKey HUE = ResourceKey.of("hue");
    private static final ResourceId LOUNGE = room("lounge");
    private static final ResourceId KITCHEN = room("kitchen");

    private final ManualScheduler scheduler = new ManualScheduler();
    private final OutcomeStore store = new OutcomeStore(Ticker.forClock(scheduler.clock()), scheduler,
        id -> Optional.empty());

    private static ResourceId room(String key) {
        return new ResourceId(HUE, ResourceKind.of("rooms"), ResourceKey.of(key));
    }

    private static CommandId id(long n) {
        return new CommandId(new UUID(0, n));
    }

    private void record(long n, ResourceId resource, String client) {
        QueuedCommand command = new QueuedCommand(TestSpecs.plain("cmd" + n), id(n), resource,
            scheduler.clock().instant(), client);
        store.record(command, new Outcome.Succeeded(false, null), null, scheduler.clock().instant());
        scheduler.advance(Duration.ofSeconds(1));
    }

    private static List<CommandId> ids(List<OutcomeStore.Listed> listed) {
        return listed.stream().map(entry -> entry.status().commandId()).toList();
    }

    @Test
    void listsNewestFirstWithTheResourceAndTheCaller() {
        record(1, LOUNGE, "deck");
        record(2, KITCHEN, "cinelight");
        record(3, LOUNGE, "deck");

        List<OutcomeStore.Listed> listed = store.recent(null, null, 10);

        assertThat(ids(listed)).containsExactly(id(3), id(2), id(1));
        assertThat(listed.get(1).resource()).isEqualTo(KITCHEN);
        assertThat(listed.get(1).status().clientId()).isEqualTo("cinelight");
        assertThat(listed.get(1).status().command()).isEqualTo("cmd2");
    }

    @Test
    void filtersByResourceAndByClientAndByBothTogether() {
        record(1, LOUNGE, "deck");
        record(2, KITCHEN, "deck");
        record(3, LOUNGE, "cinelight");

        assertThat(ids(store.recent("rooms/lounge", null, 10))).containsExactly(id(3), id(1));
        assertThat(ids(store.recent(null, "deck", 10))).containsExactly(id(2), id(1));
        assertThat(ids(store.recent("rooms/lounge", "deck", 10))).containsExactly(id(1));
        assertThat(store.recent("rooms/bedroom", null, 10)).isEmpty();
        assertThat(store.recent(null, "nobody", 10)).isEmpty();
    }

    @Test
    void theLimitCountsMatchesNotEntriesLookedAt() {
        record(1, LOUNGE, "deck");
        record(2, KITCHEN, "deck");
        record(3, KITCHEN, "deck");
        record(4, LOUNGE, "deck");

        assertThat(ids(store.recent(null, null, 2))).containsExactly(id(4), id(3));
        assertThat(ids(store.recent("rooms/lounge", null, 1))).containsExactly(id(4));
        assertThat(ids(store.recent("rooms/lounge", null, 5))).containsExactly(id(4), id(1));
        assertThat(store.recent(null, null, 0)).isEmpty();
        assertThat(store.recent(null, null, -1)).isEmpty();
    }

    @Test
    void expiredOutcomesAreNotListed() {
        record(1, LOUNGE, "deck");
        scheduler.advance(OutcomeStore.TTL);
        record(2, LOUNGE, "deck");

        assertThat(ids(store.recent(null, null, 10))).containsExactly(id(2));
    }

    @Test
    void aRedirectedOutcomeKeepsItsPlaceInTheListing() {
        record(1, LOUNGE, "deck");
        store.record(new QueuedCommand(TestSpecs.plain("cmd3"), id(3), LOUNGE, scheduler.clock().instant(), "deck"),
            new Outcome.Merged(id(2)), null, scheduler.clock().instant());
        scheduler.advance(Duration.ofSeconds(1));
        store.record(new QueuedCommand(TestSpecs.plain("cmd2"), id(2), LOUNGE, scheduler.clock().instant(), "deck"),
            new Outcome.Merged(id(9)), null, scheduler.clock().instant());

        List<OutcomeStore.Listed> listed = store.recent(null, null, 10);

        assertThat(ids(listed)).containsExactly(id(2), id(3), id(1));
        assertThat(listed.get(1).status().outcome()).isEqualTo(new Outcome.Merged(id(9)));
    }
}
