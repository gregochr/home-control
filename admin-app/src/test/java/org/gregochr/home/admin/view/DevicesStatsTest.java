package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;

/** The counts above the cards: what is in flight and what is offline, the household and the bridge included. */
class DevicesStatsTest {

    private static final String EMPTY_CATALOGUE = "{}";

    private static DevicesPage page(DevicesReads reads) {
        return DevicesPage.of(reads, 15);
    }

    @Test
    void theHouseholdsAndBridgesPendingCommandsCountAsInFlight() {
        DevicesReads reads = Reads.of("{\"resources\":{\"household/home\":{\"reported\":{\"online\":true},"
            + "\"pendingCommandId\":\"00000000-0000-4000-8000-000000000001\"}}}", EMPTY_CATALOGUE,
            "{\"resources\":{\"bridge/home\":{\"reported\":{\"online\":true},"
            + "\"pendingCommandId\":\"00000000-0000-4000-8000-000000000002\"}}}", EMPTY_CATALOGUE);

        assertThat(page(reads).stats()).contains(new Stat("Commands in flight", "2"));
    }

    @Test
    void theHouseholdAndTheBridgeCountAsOfflineWhenTheyAreNot() {
        DevicesReads both = Reads.of("{\"resources\":{\"household/home\":{\"reported\":{\"online\":false}}}}",
            EMPTY_CATALOGUE, "{\"resources\":{\"bridge/home\":{\"reported\":{\"online\":false}}}}",
            EMPTY_CATALOGUE);
        DevicesReads sonosOnly = Reads.of(
            "{\"resources\":{\"household/home\":{\"reported\":{\"online\":false}}}}", EMPTY_CATALOGUE,
            "{\"resources\":{\"bridge/home\":{\"reported\":{\"online\":true}}}}", EMPTY_CATALOGUE);
        DevicesReads hueOnly = Reads.of("{\"resources\":{\"household/home\":{\"reported\":{}}}}", EMPTY_CATALOGUE,
            "{\"resources\":{\"bridge/home\":{\"reported\":{\"online\":false}}}}", EMPTY_CATALOGUE);

        assertThat(page(both).stats()).contains(new Stat("Offline", "2"));
        assertThat(page(sonosOnly).stats()).contains(new Stat("Offline", "1"));
        assertThat(page(hueOnly).stats()).contains(new Stat("Offline", "1"));
    }

    @Test
    void offlineCountsRoomsAndGroupsButNotGoneOnes() {
        DevicesReads reads = Reads.of("{\"resources\":{\"rooms/a\":{\"reported\":{\"online\":false}},"
            + "\"rooms/b\":{\"reported\":{\"online\":false,\"gone\":true}},"
            + "\"rooms/c\":{\"reported\":{\"online\":true}}}}", EMPTY_CATALOGUE,
            "{\"resources\":{\"rooms/a\":{\"reported\":{\"online\":false}},"
            + "\"zones/b\":{\"reported\":{\"online\":false,\"gone\":true}},"
            + "\"zones/c\":{\"reported\":{\"online\":true}}}}", EMPTY_CATALOGUE);

        assertThat(page(reads).stats()).contains(new Stat("Offline", "2"));
    }
}
