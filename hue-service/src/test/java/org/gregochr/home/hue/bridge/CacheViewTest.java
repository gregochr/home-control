package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Finding the grouped lights in a view of the bridge. */
class CacheViewTest {

    @Test
    void theHomeGroupedLightIsTheOneOwnedByTheBridgeHome() {
        CacheView view = BridgeKit.fixtureView();
        assertThat(view.homeGroupedLight()).map(GroupedLight::id).contains(FakeIds.GROUPED_HOME);
        assertThat(view.groupedLight(FakeIds.ROOM_1)).map(GroupedLight::id).contains(FakeIds.GROUPED_ROOM_1);
    }

    @Test
    void thereIsNoHomeGroupedLightWhenTheBridgeReportsNone() {
        CacheView view = BridgeKit.view(BridgeJson.mapper().readTree("{\"data\":[{\"type\":\"room\",\"id\":\""
            + FakeIds.ROOM_1 + "\"}]}"));
        assertThat(view.homeGroupedLight()).isEmpty();
    }
}
