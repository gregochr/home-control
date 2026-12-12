package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * One admission budget for every request that blocks: followers of a flight and requests waiting for a slot are
 * counted together, so exactly 16 wait in all, whatever the mix, and the next request of either kind is busy.
 */
class ArtMixedWaitersTest {

    private static final int FOLLOWERS = 6;
    private static final int SLOT_WAITERS = 10;

    private ArtRig rig;
    private ExecutorService pool;

    @BeforeEach
    void start() {
        rig = new ArtRig(ArtRig.limits(4, 1, 16, TestPatience.SOCKET), Topologies.of(1, 1, 2, 3, 4, 5));
        pool = Executors.newCachedThreadPool();
    }

    @AfterEach
    void stop() {
        rig.sonos.art().unhold();
        pool.shutdownNow();
    }

    private List<String> favourites(int count) {
        List<Favourite> listed = new ArrayList<>();
        for (int index = 1; index <= count; index++) {
            listed.add(new Favourite("FV:" + index, "Favourite " + index, FavouriteType.INSTANT_PLAY,
                "x-test:fv" + index, "<DIDL/>", "object.item", null, "/getaa?s=" + (100 + index)));
        }
        rig.states.favouritesLoaded(listed);
        return rig.states.catalogue().favourites().stream().map(entry -> entry.key().value()).toList();
    }

    private int arrivals() {
        int total = 0;
        for (int player = 1; player <= 5; player++) {
            total += rig.sonos.art().fetches(player);
        }
        return total;
    }

    @Test
    void sixteenWaitInAllWhateverTheMixAndTheNextOfEitherKindIsBusyThenTheCountsReturnToZero() throws Exception {
        for (int player = 1; player <= 5; player++) {
            rig.plays(player, "/getaa?s=" + player);
            rig.sonos.art().of(player, ArtRig.PNG);
        }
        List<String> keys = favourites(SLOT_WAITERS + 1);
        Gate gate = rig.sonos.art().hold();
        List<Future<ArtOutcome>> all = new ArrayList<>();
        for (int room = 1; room <= 4; room++) {
            int number = room;
            all.add(pool.submit(() -> rig.room(number)));
        }
        Eventually.await("four fetches hold the four slots", () -> arrivals() == 4);
        for (int count = 0; count < FOLLOWERS; count++) {
            all.add(pool.submit(() -> rig.room(1)));
        }
        Eventually.await("six requests follow the first room's fetch", () -> rig.art.followers() == FOLLOWERS);
        for (int index = 0; index < SLOT_WAITERS; index++) {
            String key = keys.get(index);
            all.add(pool.submit(() -> rig.art.favourite(key, ArtRig.ANY)));
        }
        Eventually.await("ten distinct fetches wait for a slot", () -> rig.art.slotWaiters() == SLOT_WAITERS);

        assertThat(rig.art.followers() + rig.art.slotWaiters()).isEqualTo(16);
        ArtOutcome seventeenthFollower = rig.room(1);
        ArtOutcome seventeenthSlotWaiter = rig.art.favourite(keys.get(SLOT_WAITERS), ArtRig.ANY);

        assertThat(seventeenthFollower).isInstanceOf(ArtOutcome.Failed.class);
        assertThat(((ArtOutcome.Failed) seventeenthFollower).problem().type()).isEqualTo(ProblemType.BUSY);
        assertThat(seventeenthSlotWaiter).isInstanceOf(ArtOutcome.Failed.class);
        assertThat(((ArtOutcome.Failed) seventeenthSlotWaiter).problem().type()).isEqualTo(ProblemType.BUSY);
        assertThat(rig.art.followers()).isEqualTo(FOLLOWERS);
        assertThat(rig.art.slotWaiters()).isEqualTo(SLOT_WAITERS);

        gate.release();
        for (Future<ArtOutcome> one : all) {
            assertThat(one.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtOutcome.Served.class);
        }
        assertThat(rig.art.followers()).isZero();
        assertThat(rig.art.slotWaiters()).isZero();
    }

    @Test
    void aSpentBudgetIsGivenBackWhenAWaiterLeavesSoTheNextOneMayWait() {
        WaiterBudget budget = new WaiterBudget(2);

        assertThat(budget.tryEnter(WaiterBudget.Kind.FOLLOWER)).isTrue();
        assertThat(budget.tryEnter(WaiterBudget.Kind.SLOT)).isTrue();
        assertThat(budget.tryEnter(WaiterBudget.Kind.FOLLOWER)).isFalse();
        assertThat(budget.tryEnter(WaiterBudget.Kind.SLOT)).isFalse();
        assertThat(budget.followers()).isEqualTo(1);
        assertThat(budget.slots()).isEqualTo(1);

        budget.leave(WaiterBudget.Kind.SLOT);

        assertThat(budget.slots()).isZero();
        assertThat(budget.tryEnter(WaiterBudget.Kind.FOLLOWER)).isTrue();
        assertThat(budget.followers()).isEqualTo(2);
    }
}
