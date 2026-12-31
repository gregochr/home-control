package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.WatchingReports;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** Who is told that a player cannot be used any more, and whether with it none can. */
class PlayerHealthUnusableTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final PlayerId THREE = FakeIds.player(3);

    private final ManualClock clock = new ManualClock();
    private final PlayerHealth health = new PlayerHealth(player -> { }, clock.ticker());

    /** What the listener of the unusable is told, as text. */
    private List<String> toldUnusable() {
        List<String> told = new ArrayList<>();
        health.onUnusable((players, nobodyLeft) -> told.add(players.size() + (nobodyLeft ? " last" : "")));
        return told;
    }

    private void online(PlayerId player) {
        health.track(player);
        health.reachable(player, health.mark(player));
    }

    @Test
    void onlyTheLastUsablePlayerToGoLeavesNobodyAndOnlyOnce() {
        online(ONE);
        online(TWO);
        List<String> told = toldUnusable();

        health.hardFailure(ONE, health.mark(ONE));
        health.hardFailure(TWO, health.mark(TWO));
        health.apiDisabled(TWO, health.mark(TWO));

        assertThat(told).containsExactly("1", "1 last", "1");
    }

    @Test
    void aPlayerGoingWhileAnotherIsUncheckedLeavesSomebodyUntilThatOneFails() {
        online(ONE);
        health.track(TWO);
        List<String> told = toldUnusable();

        health.hardFailure(ONE, health.mark(ONE));
        assertThat(told).containsExactly("1");
        health.hardFailure(TWO, health.mark(TWO));

        assertThat(told).containsExactly("1", "1 last");
    }

    @Test
    void theLastUsablePlayerLeavingTheTopologyLeavesNobody() {
        online(ONE);
        health.track(TWO);
        List<String> told = toldUnusable();

        health.follow(Set.of(ONE));
        assertThat(told).as("one that nobody read from").containsExactly("1");
        health.follow(Set.of());

        assertThat(told).containsExactly("1", "1 last");
    }

    /** The first loss there is: nothing was lost while the other was unchecked. */
    @Test
    void theLastUncheckedPlayerLeavingOnlyUnusableOnesLeavesNobody() {
        online(ONE);
        health.track(TWO);
        health.hardFailure(ONE, health.mark(ONE));
        List<String> told = toldUnusable();

        health.follow(Set.of(ONE));

        assertThat(told).containsExactly("1 last");
    }

    @Test
    void theLastUncheckedPlayerLeavingPlayersNeverReachedLeavesNobody() {
        health.track(ONE);
        health.track(TWO);
        health.hardFailure(ONE, health.mark(ONE));
        List<String> told = toldUnusable();

        health.follow(Set.of(ONE));

        assertThat(told).containsExactly("1 last");
    }

    @Test
    void anUncheckedPlayerLeavingWhileAnotherIsStillUncheckedLeavesSomebodyToAsk() {
        health.track(ONE);
        health.track(TWO);
        health.track(THREE);
        health.hardFailure(ONE, health.mark(ONE));
        List<String> told = toldUnusable();

        health.follow(Set.of(ONE, TWO));

        assertThat(told).containsExactly("1");
    }

    /** The players that take their place are named before they are tracked. */
    @Test
    void uncheckedPlayersReplacedByNewOnesLeaveSomebodyToAsk() {
        health.track(ONE);
        List<String> told = toldUnusable();

        health.follow(Set.of(TWO));

        assertThat(told).containsExactly("1");
    }

    @Test
    void nobodyIsLeftOnlyOnceEveryPlayerNeverReachedHasBeenFoundOut() {
        health.track(ONE);
        health.track(TWO);
        health.track(THREE);
        List<String> told = toldUnusable();

        health.hardFailure(ONE, health.mark(ONE));
        health.apiDisabled(TWO, health.mark(TWO));
        assertThat(told).as("one is still unchecked").containsExactly("1", "1");

        health.answered(THREE, health.mark(THREE));

        assertThat(told).containsExactly("1", "1", "1 last");
    }

    @Test
    void twoSilentChecksOfTheLastPlayerNeverReachedLeaveNobody() {
        health.track(ONE);
        List<String> told = toldUnusable();

        health.silent(ONE, health.mark(ONE));
        assertThat(told).isEmpty();
        clock.advance(PlayerHealth.SILENCE_APART);
        health.silent(ONE, health.mark(ONE));

        assertThat(told).containsExactly("1 last");
    }

    @Test
    void aFirstCheckThatFailsBeforeASecondAnswersLeavesSomebody() {
        health.track(ONE);
        health.track(TWO);
        List<String> told = toldUnusable();

        health.hardFailure(ONE, health.mark(ONE));
        health.reachable(TWO, health.mark(TWO));

        assertThat(told).containsExactly("1");
    }

    @Test
    void aUsablePlayerLeavingWhileAnotherStaysLeavesSomebody() {
        online(ONE);
        online(TWO);
        List<String> told = toldUnusable();

        health.follow(Set.of(ONE));

        assertThat(told).containsExactly("1");
    }

    @Test
    void noPlayerIsHeardToBeBackBeforeTheLossOfTheLastHasBeenNoted() throws Exception {
        online(ONE);
        AtomicReference<Thread> back = new AtomicReference<>();
        health.onUnusable((players, nobodyLeft) -> {
            back.set(Thread.ofPlatform().start(() -> health.reachable(ONE, health.mark(ONE))));
            WatchingReports.awaitTrue("the answer waits for the note to be taken",
                () -> back.get().getState() == Thread.State.BLOCKED);
        });

        health.hardFailure(ONE, health.mark(ONE));
        back.get().join(TestPatience.PATIENCE.toMillis());

        assertThat(back.get().isAlive()).isFalse();
    }

    @Test
    void aPlayerAlreadyUnusableIsNotSaidToBecomeSoAgain() {
        List<PlayerId> unusable = new ArrayList<>();
        online(ONE);
        health.onUnusable((players, nobodyLeft) -> unusable.addAll(players));
        health.hardFailure(ONE, health.mark(ONE));

        health.hardFailure(ONE, health.mark(ONE));

        assertThat(unusable).containsExactly(ONE);
    }

    @Test
    void aTopologyThatNamesEveryTrackedPlayerTellsOfNoneGone() {
        online(ONE);
        List<String> told = toldUnusable();

        health.follow(Set.of(ONE));

        assertThat(told).isEmpty();
    }

    @Test
    void aPlayerLeavingAfterNobodyWasLeftIsNotTheLossAgain() {
        online(ONE);
        online(TWO);
        health.hardFailure(ONE, health.mark(ONE));
        health.hardFailure(TWO, health.mark(TWO));
        List<String> told = toldUnusable();

        health.follow(Set.of(TWO));

        assertThat(told).containsExactly("1");
    }

    /** A first topology may name no player: a read of the grouping then has nobody whose going could lose it. */
    @Test
    void beforeAnyPlayerIsTrackedThereIsSomebodyLeftToReadFrom() {
        assertThat(health.somebodyLeft()).isTrue();
        health.follow(Set.of());
        assertThat(health.somebodyLeft()).isTrue();

        online(ONE);
        health.follow(Set.of());

        assertThat(health.somebodyLeft()).isFalse();
    }

    @Test
    void withEventsOnePlayerSilentToOneCheckIsStillReadFromAndNothingOfItsIsLost() {
        Sources sources = new Sources(new ListenerHub(Runnable::run), new TopologyCache(topology -> { }));
        sources.liveness(key -> true);
        sources.readsFrom(health::somebodyLeft, health::usable);
        health.onUnusable(sources::silenced);
        online(ONE);
        LinkKey sound = new LinkKey(ONE, EventService.RENDERING_CONTROL);

        health.silent(ONE, health.mark(ONE));

        assertThat(sources.mayBeHeard(ONE)).isTrue();
        assertThat(sources.mayBeHeard()).isTrue();
        assertThat(sources.losses(sound)).isZero();

        clock.advance(PlayerHealth.SILENCE_APART);
        health.silent(ONE, health.mark(ONE));

        assertThat(sources.mayBeHeard(ONE)).isFalse();
        assertThat(sources.mayBeHeard()).isFalse();
        assertThat(sources.unheard(sound)).isTrue();
    }
}
