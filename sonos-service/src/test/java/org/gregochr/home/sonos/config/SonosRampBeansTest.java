package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.sonos.command.ReloadWindows;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.sonos.room.RoomStates;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** The bean's pacer hands the runner's calls to the Sonos pacing, the hand-back of a declined choice included. */
class SonosRampBeansTest {

    @Test
    void theHandBackOfAChoiceGoesToThePacing() {
        RampPacer pacer = new SonosRampBeans().rampPacer();
        RampView ramp = Mockito.mock(RampView.class);
        Mockito.when(ramp.id()).thenReturn(new CommandId(UUID.randomUUID()));

        pacer.declined(ramp);

        assertThat(pacer.choose(List.of(), 0L)).isEmpty();
        Mockito.verify(ramp, Mockito.atLeastOnce()).id();
    }

    @Test
    void theBeansWatchAnswersForReportsOfNoRoomAndIgnoresThemWhileAPauseIsTried() {
        RampWatch watch = new SonosRampBeans().rampWatch(Mockito.mock(RoomStates.class), () -> 0L,
            SonosRampSettings.DEFAULT, new ReloadWindows(() -> 0L));
        RampView ramp = Mockito.mock(RampView.class);

        assertThat(watch.onReport("a", "b", ramp)).isEqualTo(WatchResult.NONE);
        watch.onPausing("a", "b", ramp);
    }
}
