package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The household's sources are the household's: whoever is the anchor after a change is asked, whichever player's
 * change it was.
 */
class HouseholdAskedOfTheAnchorTest {

    private final SubHarness harness = new SubHarness(TestTimings.normal(), false);
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final List<LinkKey> reads = new ArrayList<>();
    private final ListenerHub hub = new ListenerHub(tasks::add);
    private final TopologyCache cache = new TopologyCache(hub::topologyChanged);
    private final Sources sources = new Sources(hub, cache);
    private final PlayerHealth health = new PlayerHealth(hub::statusChanged, harness.clock.ticker());

    @AfterEach
    void stop() {
        harness.close();
    }

    private void run() {
        while (!tasks.isEmpty()) {
            tasks.remove().run();
        }
    }

    @Test
    void theAnchorThatMovedDuringAnotherPlayersTurnIsAskedForTheHousehold() {
        health.onUnusable(sources::silenced);
        hub.add(new LinkReactions(health, cache, new Anchors(), harness.manager, reads::add, player -> { },
            new HouseholdReads(sources, key -> false, reads::add), harness.clock.ticker(), harness.scheduler,
            Runnable::run));
        Topology both = Topologies.of(1, Map.of(1, harness.address().getPort(), 2, harness.address().getPort()), 1, 2);
        PlayerId first = new Anchors().of(both, id -> true).orElseThrow().id();
        PlayerId other = first.equals(FakeIds.player(1)) ? FakeIds.player(2) : FakeIds.player(1);
        cache.offer(both);
        run();
        health.reachable(first, health.mark(first));
        run();
        // the other has been checked and is of no use, so that the first going leaves nobody
        health.hardFailure(other, health.mark(other));
        health.hardFailure(first, health.mark(first));
        run();
        LinkKey zones = new LinkKey(other, EventService.ZONE_GROUP_TOPOLOGY);
        assertThat(sources.unheard(zones)).isTrue();
        reads.clear();
        // both are back before the listeners hear of either, so the first is the anchor again when the other's turn
        // comes; it then fails before its own
        hub.add(new DeviceListener() {
            private boolean done;

            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void statusChanged(PlayerId player) {
                if (!done) {
                    done = true;
                    harness.clock.advance(Duration.ofSeconds(1));
                    health.hardFailure(first, health.mark(first));
                }
            }
        });
        harness.clock.advance(Duration.ofSeconds(1));
        health.reachable(other, health.mark(other));
        health.reachable(first, health.mark(first));
        run();

        assertThat(health.usable(first)).isFalse();
        assertThat(reads).contains(zones, new LinkKey(other, EventService.CONTENT_DIRECTORY));
    }

    @Test
    void anAnchorThatStaysTheAnchorIsStillAskedAtEachChangeOfItsStatus() {
        sources.liveness(key -> true);
        LinkReactions reactions = new LinkReactions(health, cache, new Anchors(), harness.manager, reads::add,
            player -> { }, new HouseholdReads(sources, key -> false, reads::add), harness.clock.ticker(),
            harness.scheduler, Runnable::run);
        cache.offer(Topologies.of(1, Map.of(1, harness.address().getPort()), 1));
        PlayerId anchor = FakeIds.player(1);
        health.track(anchor);
        health.reachable(anchor, health.mark(anchor));
        reactions.statusChanged(anchor);
        reads.clear();
        // a return's reads are spaced (ADR-0043); past the spacing they are made at once
        harness.clock.advance(ReturnReads.SPACING);

        reactions.statusChanged(anchor);

        assertThat(reads).contains(new LinkKey(anchor, EventService.ZONE_GROUP_TOPOLOGY),
            new LinkKey(anchor, EventService.CONTENT_DIRECTORY));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void oneChangeOfStatusAsksTheAnchorOnceForEach(boolean eventing) {
        if (eventing) {
            sources.liveness(key -> true);
        }
        LinkReactions reactions = new LinkReactions(health, cache, new Anchors(), harness.manager, reads::add,
            player -> { }, new HouseholdReads(sources, key -> false, reads::add), harness.clock.ticker(),
            harness.scheduler, Runnable::run);
        Topology alone = Topologies.of(1, Map.of(1, harness.address().getPort()), 1);
        cache.offer(alone);
        PlayerId anchor = FakeIds.player(1);
        LinkKey zones = new LinkKey(anchor, EventService.ZONE_GROUP_TOPOLOGY);
        LinkKey favourites = new LinkKey(anchor, EventService.CONTENT_DIRECTORY);
        health.track(anchor);
        health.reachable(anchor, health.mark(anchor));

        // the anchor is new to the household's reads, and the change that made it so is its own
        reactions.statusChanged(anchor);
        assertThat(reads).contains(zones, favourites).doesNotHaveDuplicates();

        reads.clear();
        sources.lost(zones);
        sources.lost(favourites);
        harness.clock.advance(ReturnReads.SPACING);
        reactions.statusChanged(anchor);
        assertThat(reads).contains(zones, favourites).doesNotHaveDuplicates();

        // that ask counts for the loss, so what changes nothing of the anchor does not ask for it again
        reads.clear();
        reactions.topologyChanged(alone);
        assertThat(reads).doesNotContain(zones, favourites);
    }

    private final PlayerId one = FakeIds.player(1);
    private final List<LinkKey> waiting = new ArrayList<>();
    private final HouseholdReads household = new HouseholdReads(sources, waiting::contains, reads::add);

    private LinkKey zones() {
        return new LinkKey(one, EventService.ZONE_GROUP_TOPOLOGY);
    }

    private LinkKey favourites() {
        return new LinkKey(one, EventService.CONTENT_DIRECTORY);
    }

    @Test
    void withoutEventsALossIsAskedForOnceAndNotAheadOfAReadThatWaits() {
        household.of(Optional.of(one));
        reads.clear();
        household.of(Optional.of(one));
        assertThat(reads).as("nothing lost").isEmpty();

        sources.silenced(List.of(), true);
        household.of(Optional.of(one));
        household.of(Optional.of(one));
        assertThat(reads).containsExactly(zones(), favourites());

        reads.clear();
        sources.lost(zones());
        waiting.add(zones());
        household.of(Optional.of(one));
        assertThat(reads).as("the wait that grows is not cut short").isEmpty();
    }

    @Test
    void withEventsEachNewAnchorIsAskedOnceAndALossAsksNothingHere() {
        sources.liveness(key -> true);

        household.of(Optional.of(one));
        sources.lost(zones());
        household.of(Optional.of(one));
        assertThat(reads).containsExactly(zones(), favourites());

        reads.clear();
        household.of(Optional.empty());
        household.of(Optional.of(one));
        assertThat(reads).containsExactly(zones(), favourites());
    }
}
