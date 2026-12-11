package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;

/** A light is found by the bridge's own id, which is how a read of the bridge names it. */
class LightLookupTest {

    private static Catalogue.LightEntry light(String key, String hueId) {
        return new Catalogue.LightEntry(ResourceKey.of(key), HueIds.of(hueId), hueId, "Name", List.of(),
            List.of(), false);
    }

    private final Catalogue catalogue = new Catalogue(List.of(), List.of(), List.of(),
        List.of(light("desk", "hue-1"), light("lamp", "hue-2")), List.of(), OverlapMap.NONE, null);

    @Test
    void aLightIsFoundByTheBridgesIdAmongSeveral() {
        assertThat(catalogue.lightByHueId("hue-2")).map(found -> found.key().value()).contains("lamp");
        assertThat(catalogue.lightByHueId("hue-1")).map(found -> found.key().value()).contains("desk");
    }

    @Test
    void aLightThatIsNotInTheCatalogueIsNotFoundAndNeitherIsAnythingInAnEmptyOne() {
        assertThat(catalogue.lightByHueId("hue-3")).isEmpty();
        assertThat(Catalogue.EMPTY.lightByHueId("hue-1")).isEmpty();
    }

    @Test
    void theOpaqueIdIsNotTheBridgesId() {
        assertThat(catalogue.lightByHueId(HueIds.of("hue-1"))).isEmpty();
    }
}
