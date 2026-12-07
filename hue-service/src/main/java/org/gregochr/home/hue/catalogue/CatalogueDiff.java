package org.gregochr.home.hue.catalogue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * What changed between two catalogues, as far as keys go: a resource that kept its Hue id but got a new key. Keys
 * are public API, so a rename is logged (by key, never by name); the service also emits {@code catalogue-changed}
 * for any difference at all, which {@link Catalogue#equals} decides.
 */
final class CatalogueDiff {

    /**
     * One resource whose key changed.
     *
     * @param kind rooms, zones, scenes or lights
     * @param from its old key
     * @param to its new key
     */
    record Rename(String kind, String from, String to) {
    }

    private CatalogueDiff() {
    }

    static List<Rename> renames(Catalogue before, Catalogue after) {
        List<Rename> renames = new ArrayList<>();
        collect(HueKinds.ROOMS.value(), before.rooms(), after.rooms(), Catalogue.Group::hueId,
            group -> group.key().value(), renames);
        collect(HueKinds.ZONES.value(), before.zones(), after.zones(), Catalogue.Group::hueId,
            group -> group.key().value(), renames);
        collect(HueKinds.SCENES.value(), before.scenes(), after.scenes(), Catalogue.SceneEntry::hueId,
            scene -> scene.key().value(), renames);
        collect(HueKinds.LIGHTS.value(), before.lights(), after.lights(), Catalogue.LightEntry::hueId,
            light -> light.key().value(), renames);
        return renames;
    }

    private static <T> void collect(String kind, List<T> before, List<T> after, Function<T, String> hueId,
            Function<T, String> key, List<Rename> into) {
        Map<String, String> was = new HashMap<>();
        before.forEach(entry -> was.put(hueId.apply(entry), key.apply(entry)));
        for (T entry : after) {
            String old = was.get(hueId.apply(entry));
            if (old != null && !old.equals(key.apply(entry))) {
                into.add(new Rename(kind, old, key.apply(entry)));
            }
        }
    }
}
