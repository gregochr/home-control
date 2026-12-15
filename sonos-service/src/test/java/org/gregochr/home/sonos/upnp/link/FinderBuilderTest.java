package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;
import org.junit.jupiter.api.Test;

/** The two ways of checking players cannot be asked for together, and a finder needs both of its lookups. */
class FinderBuilderTest {

    private static final Function<InetSocketAddress, Optional<PlayerId>> NOBODY = address -> Optional.empty();

    @Test
    void checkingPlayersByFunctionAndOverTcpAtOnceIsRefusedInEitherOrder() {
        assertThatIllegalStateException().isThrownBy(() -> FinderBuilder.over(null).players(NOBODY)
            .playersOverTcp());
        assertThatIllegalStateException().isThrownBy(() -> FinderBuilder.over(null).playersOverTcp()
            .players(NOBODY));
    }

    @Test
    void aFinderWithoutAHouseholdLookupOrAPlayerCheckIsRefused() {
        assertThatNullPointerException().isThrownBy(() -> new HouseholdFinder(List::of, List::of, null, List.of(),
            address -> true, Ticker.system(), Duration.ofSeconds(1), null, PlayerCheck.NONE))
            .withMessage("householdOf");
        assertThatNullPointerException().isThrownBy(() -> new HouseholdFinder(List::of, List::of, null, List.of(),
            address -> true, Ticker.system(), Duration.ofSeconds(1), address -> Optional.empty(), null))
            .withMessage("playerCheck");
    }
}
