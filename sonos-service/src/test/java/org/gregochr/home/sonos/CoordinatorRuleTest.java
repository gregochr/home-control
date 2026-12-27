package org.gregochr.home.sonos;

import org.gregochr.home.platform.core.testing.RuleBites;
import org.gregochr.home.sonos.fixtures.PlaysAnItemWithoutTheHold;
import org.junit.jupiter.api.Test;

/** The coordinator rule matches calls by name, so this shows that it covers an item's play. */
class CoordinatorRuleTest {

    @Test
    void anItemPlayedAnywhereButTheHoldIsRefused() {
        RuleBites.assertRejects(SonosArchitectureTest.ONLY_COORDINATOR_HOLD_CALLS_A_COORDINATOR,
            "SonosTransport.playItem(",
            PlaysAnItemWithoutTheHold.class);
    }
}
