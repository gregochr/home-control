package org.gregochr.home.hue.catalogue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.hue.bridge.ColorTemperature;
import org.gregochr.home.hue.bridge.GroupedLight;
import org.gregochr.home.hue.bridge.Light;
import org.gregochr.home.platform.core.state.Known;

/**
 * Works out the reported state of rooms, zones and {@code bridge/home} from the bridge's cache and the catalogue.
 * It is pure; the service decides when to call it and the state store drops a state that did not change.
 */
final class StateProjector {

    private static final int BRIGHTNESS_SCALE = 2;
    private static final String INACTIVE = "inactive";

    private StateProjector() {
    }

    static GroupState group(Catalogue.Group group, Catalogue catalogue, CacheView view, Known<Boolean> online,
            boolean heard, Instant snapshotAt) {
        GroupedLight grouped = view.groupedLight(group.hueId()).orElse(null);
        Boolean on = grouped == null || grouped.on() == null ? null : grouped.on().on();
        Double brightness = grouped == null || grouped.dimming() == null ? null
            : round(grouped.dimming().brightness());
        // a report that says offline stands by no light, whether or not the stream has been said to be lost
        boolean stood = heard && !online.isKnown(false);
        return GroupState.of(new GroupState.Said(Known.of(group.id()), online, Known.of(on).onlyIf(stood),
            Known.of(brightness).onlyIf(stood), Known.of(mirek(group, view)).onlyIf(stood),
            Known.of(activeScene(group, catalogue, view)).onlyIf(stood), Known.of(snapshotAt)));
    }

    /**
     * The mean {@code color_temperature.mirek} of the group's lights that are on and whose mirek is valid, rounded
     * half up ({@link Math#round(double)}: 153.5 gives 154); null if no light qualifies. A light that is off, one
     * that shows an xy colour ({@code mirek_valid} false), and one with no colour temperature do not count. The
     * value is approximate: each light clamps a request to its own range, so it may differ from the one asked for.
     */
    private static Integer mirek(Catalogue.Group group, CacheView view) {
        Set<String> ids = view.lightsOf(group.hueId());
        List<Integer> mireks = view.lights().stream()
            .filter(light -> ids.contains(light.id()))
            .filter(light -> light.on() != null && Boolean.TRUE.equals(light.on().on()))
            .map(Light::colorTemperature)
            .filter(temperature -> temperature != null && temperature.mirekValid() && temperature.mirek() != null)
            .map(ColorTemperature::mirek)
            .toList();
        if (mireks.isEmpty()) {
            return null;
        }
        long sum = mireks.stream().mapToLong(Integer::longValue).sum();
        return (int) Math.round((double) sum / mireks.size());
    }

    /**
     * The home's state. What the bridge holds (its id, whether the home is on, what has no key) is unknown until it
     * has been read once.
     *
     * @param catalogue the catalogue, or null before the first full read
     */
    static HomeState home(Catalogue catalogue, CacheView view, Known<Boolean> online, Known<Boolean> tlsFailed,
            Known<Boolean> keyRejected, boolean heard) {
        boolean read = catalogue != null;
        String id = view.bridge().map(bridge -> HueIds.of(bridge.id())).orElse(null);
        Boolean on = view.homeGroupedLight().map(GroupedLight::on).map(state -> state.on()).orElse(null);
        List<String> unresolved = read ? catalogue.unresolved().stream().map(Catalogue.Unresolved::label).distinct()
            .sorted().toList() : List.of();
        return HomeState.of(new HomeState.Said(Known.of(id).onlyIf(read), online, tlsFailed, keyRejected,
            Known.of(on).onlyIf(read && heard && !online.isKnown(false)),
            Known.of(unresolved).onlyIf(read && heard)));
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
