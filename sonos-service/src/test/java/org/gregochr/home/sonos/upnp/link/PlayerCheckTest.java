package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.Optional;

import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

class PlayerCheckTest {

    @Test
    void noCheckIsAValueOfItsOwnNotANullFunction() {
        assertThat(PlayerCheck.NONE).isInstanceOf(PlayerCheck.None.class);
    }

    @Test
    void aCheckKeepsTheFunctionItWasGiven() {
        PlayerCheck check = PlayerCheck.asking(address -> Optional.of(FakeIds.player(1)));

        assertThat(check).isInstanceOf(PlayerCheck.Asks.class);
        assertThat(((PlayerCheck.Asks) check).playerOf().apply(null)).contains(FakeIds.player(1));
    }

    @Test
    void aCheckWithoutAFunctionIsRefusedNamingIt() {
        assertThatNullPointerException().isThrownBy(() -> PlayerCheck.asking(null)).withMessage("playerOf");
    }
}
