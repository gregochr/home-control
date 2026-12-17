package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

/** The ramp limit of the {@code sonos} section. */
class SonosPropertiesRampsTest {

    @Test
    void theLimitIsKept() {
        assertThat(new SonosProperties.Ramps(4).maxActive()).isEqualTo(4);
    }

    @Test
    void oneRoomAtOnceIsAllowed() {
        assertThat(new SonosProperties.Ramps(1).maxActive()).isEqualTo(1);
    }

    @Test
    void noRoomsAtOnceIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SonosProperties.Ramps(0))
            .withMessageContaining("max-active");
    }
}
