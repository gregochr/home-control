package org.gregochr.home.hue.catalogue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.hue.bridge.GroupedLight;

/**
 * Works out the reported state of rooms, zones and {@code bridge/home} from the bridge's cache and the catalogue.
 * It is pure; the service decides when to call it and the state store drops a state that did not change.
 */
final class StateProjector {

    private static final int BRIGHTNESS_SCALE = 2;
    private static final String INACTIVE = "inactive";

    private StateProjector() {
    }

    static GroupState group(Catalogue.Group group, Catalogue catalogue, CacheView view, boolean online,
            Instant snapshotAt) {
        GroupedLight grouped = view.groupedLight(group.hueId()).orElse(null);
        Boolean on = grouped == null || grouped.on() == null ? null : grouped.on().on();
        Double brightness = grouped == null || grouped.dimming() == null ? null
            : round(grouped.dimming().brightness());
        return new GroupState(group.id(), online, on, brightness, activeScene(group, catalogue, view), snapshotAt);
    }

    static HomeState home(Catalogue catalogue, CacheView view, boolean online, boolean tlsFailed,
            boolean keyRejected) {
        String id = view.bridge().map(bridge -> HueIds.of(bridge.id())).orElse(null);
        Boolean on = view.homeGroupedLight().map(GroupedLight::on).map(state -> state.on()).orElse(null);
        List<String> unresolved = catalogue.unresolved().stream().map(Catalogue.Unresolved::label).distinct().sorted()
            .toList();
        return new HomeState(id, online, tlsFailed, keyRejected, on, unresolved);
    }

    /**
     * The key of the group's one keyed scene that is not inactive; null if none is, or if more than one is. A scene
     * with no key (not in the catalogue) is not counted, so it cannot hide the one that is.
     */
    private static String activeScene(Catalogue.Group group, Catalogue catalogue, CacheView view) {
        Map<String, String> keys = new HashMap<>();
        catalogue.scenes().forEach(entry -> keys.put(entry.hueId(), entry.key().value()));
        List<String> active = view.scenes().stream()
            .filter(scene -> scene.group() != null && group.hueId().equals(scene.group().rid()))
            .filter(scene -> scene.status() != null && scene.status().active() != null
                && !INACTIVE.equals(scene.status().active()))
            .map(scene -> keys.get(scene.id()))
            .filter(Objects::nonNull)
            .toList();
        return active.size() == 1 ? active.get(0) : null;
    }

    static Double round(Double brightness) {
        return brightness == null ? null
            : BigDecimal.valueOf(brightness).setScale(BRIGHTNESS_SCALE, RoundingMode.HALF_UP).doubleValue();
    }
}
