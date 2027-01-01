package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** How often a player's return is let read it (ADR-0043). */
class ReturnReadsTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final Duration SECOND = Duration.ofSeconds(1);

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final List<PlayerId> read = new ArrayList<>();
    private boolean usable = true;
    private final ReturnReads returns = new ReturnReads(clock.ticker(), scheduler, Runnable::run, player -> usable,
        read::add);

    private void pass(int seconds) {
        for (int second = 0; second < seconds; second++) {
            scheduler.advance(SECOND);
        }
    }

    @Test
    void theFirstReturnIsReadAtOnceAndEachPlayerHasItsOwnTime() {
        returns.returned(ONE);
        returns.returned(TWO);

        assertThat(read).containsExactly(ONE, TWO);
    }

    @Test
    void returnsWithinTenSecondsBecomeOneReadWhenTheyAreOver() {
        returns.returned(ONE);
        pass(2);
        returns.returned(ONE);
        returns.returned(ONE);
        pass(7);
        assertThat(read).containsExactly(ONE);

        pass(1);

        assertThat(read).containsExactly(ONE, ONE);
        pass(60);
        assertThat(read).hasSize(2);
    }

    @Test
    void theReadThatWaitedStartsTheNextTenSeconds() {
        returns.returned(ONE);
        returns.returned(ONE);
        pass(10);
        returns.returned(ONE);
        pass(9);
        assertThat(read).hasSize(2);

        pass(1);

        assertThat(read).hasSize(3);
    }

    @Test
    void aReturnAfterTenQuietSecondsIsReadAtOnce() {
        returns.returned(ONE);
        pass(10);

        returns.returned(ONE);

        assertThat(read).hasSize(2);
    }

    @Test
    void aPlayerGoneAgainWhenItsTimeIsOverIsNotReadAndItsNextReturnIsReadAtOnce() {
        returns.returned(ONE);
        returns.returned(ONE);
        usable = false;
        pass(11);
        assertThat(read).hasSize(1);
        usable = true;

        returns.returned(ONE);

        assertThat(read).hasSize(2);
    }

    @Test
    void aForgottenPlayersWaitingReadIsDroppedAndItStartsAfresh() {
        returns.returned(ONE);
        returns.returned(ONE);
        returns.retain(Set.of(TWO));

        returns.returned(ONE);

        assertThat(read).hasSize(2);
        pass(30);
        assertThat(read).hasSize(2);
    }

    @Test
    void aPlayerStillNamedKeepsItsTime() {
        returns.returned(ONE);
        returns.retain(Set.of(ONE, TWO));

        returns.returned(ONE);

        assertThat(read).hasSize(1);
    }

    @Test
    void nothingIsReadAfterAStop() {
        returns.returned(ONE);
        returns.returned(ONE);

        returns.stop();
        pass(30);
        returns.returned(TWO);

        assertThat(read).containsExactly(ONE);
    }
}
