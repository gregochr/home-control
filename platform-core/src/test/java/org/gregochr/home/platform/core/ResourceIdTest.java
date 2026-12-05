package org.gregochr.home.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.Test;

class ResourceIdTest {

    private final ResourceId lounge = new ResourceId(ResourceKey.of("hue"), ResourceKind.of("rooms"),
        ResourceKey.of("lounge"));

    @Test
    void pathIsKindSlashKey() {
        assertThat(lounge.path()).isEqualTo("rooms/lounge");
    }

    @Test
    void identityPrefixesTheService() {
        assertThat(lounge.identity()).isEqualTo("hue:rooms/lounge");
    }

    @Test
    void sameKindAndKeyInTwoServicesAreDifferentResources() {
        ResourceId sonosLounge = new ResourceId(ResourceKey.of("sonos"), ResourceKind.of("rooms"),
            ResourceKey.of("lounge"));
        assertThat(sonosLounge.path()).isEqualTo(lounge.path());
        assertThat(sonosLounge.identity()).isEqualTo("sonos:rooms/lounge");
        assertThat(sonosLounge).isNotEqualTo(lounge);
    }

    @Test
    void rejectsMissingParts() {
        ResourceKey hue = ResourceKey.of("hue");
        ResourceKind rooms = ResourceKind.of("rooms");
        assertThatNullPointerException().isThrownBy(() -> new ResourceId(null, rooms, hue))
            .withMessage("service");
        assertThatNullPointerException().isThrownBy(() -> new ResourceId(hue, null, hue)).withMessage("kind");
        assertThatNullPointerException().isThrownBy(() -> new ResourceId(hue, rooms, null)).withMessage("key");
    }
}
