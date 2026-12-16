package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** Which installed ramps share the bridge's calls. */
class ActiveRampsTest {

    private static final long SECOND = Ticker.nanos(Duration.ofSeconds(1));

    private final CommandLedger ledger = Mockito.mock(CommandLedger.class);

    private int running(RampView.Phase phase, long nowTick) {
        Mockito.when(ledger.ramp(Fx.ROOM_1)).thenReturn(Optional.of(RampViews.linear().phase(phase).build()));
        return ActiveRamps.running(ledger, Fx.catalogue(), nowTick);
    }

    @Test
    void aRampThatIsRunningCounts() {
        assertThat(running(RampView.Phase.RUNNING, RampViews.START_TICK)).isEqualTo(1);
    }

    @Test
    void aRampScheduledForLaterTakesNoSlotYet() {
        assertThat(running(RampView.Phase.SCHEDULED, RampViews.START_TICK - SECOND)).isZero();
    }

    @Test
    void aRampWhoseStartHasComeCountsEvenWhileItWaitsForTheFirstCall() {
        assertThat(running(RampView.Phase.SCHEDULED, RampViews.START_TICK)).isEqualTo(1);
        assertThat(running(RampView.Phase.SCHEDULED, RampViews.START_TICK + SECOND)).isEqualTo(1);
    }

    @Test
    void noRampsIsNoneCounted() {
        assertThat(ActiveRamps.running(ledger, Fx.catalogue(), RampViews.START_TICK)).isZero();
    }
}
