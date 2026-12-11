package org.gregochr.home.hue.catalogue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.hue.bridge.GroupedLight;
import org.gregochr.home.hue.bridge.Light;
import org.gregochr.home.hue.bridge.Metadata;
import org.gregochr.home.hue.bridge.Scene;
import org.gregochr.home.hue.bridge.SceneAction;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.naming.KeyDerivation;
import org.gregochr.home.platform.core.text.DeviceText;

/**
 * Builds the {@link Catalogue} from a view of the bridge and the owner's pins (STEP-3, "Keys and pins" and "The
 * catalogue and the overlap map"). It is pure: the same view and pins always give an equal catalogue.
 */
public final class CatalogueBuilder {

    /** The longest name the catalogue shows, in code points. */
    static final int NAME_LENGTH = 64;

    static final String NO_GROUP = "no-group";

    private static final int LEVEL_SCALE = 2;

    private CatalogueBuilder() {
    }

    /**
     * Builds the catalogue.
     *
     * @param view the bridge as the cache last saw it
     * @param pins the owner's pins
     * @return the catalogue
     */
    public static Catalogue build(CacheView view, Pins pins) {
        List<Catalogue.Unresolved> unresolved = new ArrayList<>();
        List<Catalogue.Group> rooms = groups(view, pins, HueKinds.ROOMS, unresolved);
        List<Catalogue.Group> zones = groups(view, pins, HueKinds.ZONES, unresolved);
        List<Catalogue.Group> groups = new ArrayList<>(rooms);
        groups.addAll(zones);
        List<Catalogue.LightEntry> lights = lights(view, pins, groups, unresolved);
        List<Catalogue.Group> withLights = withLightKeys(groups, view, lights);
        List<Catalogue.SceneEntry> scenes = scenes(view, pins, withLights, unresolved);
        unresolved.sort(Comparator.comparing(Catalogue.Unresolved::kind).thenComparing(Catalogue.Unresolved::id)
            .thenComparing(Catalogue.Unresolved::reason));
        return new Catalogue(inKind(withLights, HueKinds.ROOMS), inKind(withLights, HueKinds.ZONES), scenes, lights,
            unresolved, OverlapMap.of(withLights), view.homeGroupedLight().map(GroupedLight::id).orElse(null));
    }

    private static List<Catalogue.Group> groups(CacheView view, Pins pins, ResourceKind kind,
            List<Catalogue.Unresolved> unresolved) {
        record Source(String hueId, String name, Set<String> lightIds) {
        }
        List<Source> sources = new ArrayList<>();
        if (HueKinds.ROOMS.equals(kind)) {
            view.rooms().forEach(room -> sources.add(new Source(room.id(), name(room.metadata()),
                view.lightsOf(room.id()))));
        } else {
            view.zones().forEach(zone -> sources.add(new Source(zone.id(), name(zone.metadata()),
                view.lightsOf(zone.id()))));
        }
        List<KeyResolver.Candidate> candidates = sources.stream().map(source -> new KeyResolver.Candidate(
            HueIds.of(source.hueId()), KeyDerivation.derive(source.name()))).toList();
        KeyResolver.Result result = KeyResolver.resolve(kind, pins.of(kind), candidates);
        unresolved.addAll(result.unresolved());
        List<Catalogue.Group> groups = new ArrayList<>();
        for (Source source : sources) {
            String key = result.keys().get(HueIds.of(source.hueId()));
            if (key != null) {
                String groupedLight = view.groupedLight(source.hueId()).map(GroupedLight::id).orElse(null);
                groups.add(new Catalogue.Group(kind, ResourceKey.of(key), HueIds.of(source.hueId()), source.hueId(),
                    source.name(), groupedLight, Set.copyOf(source.lightIds()), List.of(),
                    result.pinned().contains(HueIds.of(source.hueId()))));
            }
        }
        return groups;
    }

    private static List<Catalogue.LightEntry> lights(CacheView view, Pins pins, List<Catalogue.Group> groups,
            List<Catalogue.Unresolved> unresolved) {
        List<KeyResolver.Candidate> candidates = view.lights().stream().map(light -> new KeyResolver.Candidate(
            HueIds.of(light.id()), KeyDerivation.derive(name(light.metadata())))).toList();
        KeyResolver.Result result = KeyResolver.resolve(HueKinds.LIGHTS, pins.lights(), candidates);
        unresolved.addAll(result.unresolved());
        List<Catalogue.LightEntry> lights = new ArrayList<>();
        for (Light light : view.lights()) {
            String key = result.keys().get(HueIds.of(light.id()));
            if (key != null) {
                lights.add(new Catalogue.LightEntry(ResourceKey.of(key), HueIds.of(light.id()), light.id(),
                    name(light.metadata()), groupsHolding(light.id(), groups), capabilities(light),
                    result.pinned().contains(HueIds.of(light.id()))));
            }
        }
        lights.sort(Comparator.comparing(entry -> entry.key().value()));
        return lights;
    }

    private static List<ResourceId> groupsHolding(String lightHueId, List<Catalogue.Group> groups) {
        return groups.stream().filter(group -> group.lightIds().contains(lightHueId)).map(Catalogue.Group::resource)
            .sorted(Comparator.comparing(ResourceId::path)).toList();
    }

    static List<String> capabilities(Light light) {
        List<String> capabilities = new ArrayList<>();
        if (light.dimming() != null) {
            capabilities.add("dimming");
        }
        if (light.colorTemperature() != null) {
            capabilities.add("colour_temperature");
        }
        if (light.color() != null) {
            capabilities.add("colour");
        }
        if (light.gradient() != null) {
            capabilities.add("gradient");
        }
        if (light.effects() != null) {
            capabilities.add("effects");
        }
        return List.copyOf(capabilities);
    }

    private static List<Catalogue.Group> withLightKeys(List<Catalogue.Group> groups, CacheView view,
            List<Catalogue.LightEntry> lights) {
        Map<String, String> keyByHueId = new HashMap<>();
        lights.forEach(light -> keyByHueId.put(light.hueId(), light.key().value()));
        return groups.stream().map(group -> {
            Set<String> keys = new TreeSet<>();
            view.lightsOf(group.hueId()).forEach(hueId -> Optional.ofNullable(keyByHueId.get(hueId))
                .ifPresent(keys::add));
            return new Catalogue.Group(group.kind(), group.key(), group.id(), group.hueId(), group.name(),
                group.groupedLightId(), group.lightIds(), List.copyOf(keys), group.pinned());
        }).sorted(Comparator.comparing(group -> group.key().value())).toList();
    }

    private static List<Catalogue.SceneEntry> scenes(CacheView view, Pins pins, List<Catalogue.Group> groups,
            List<Catalogue.Unresolved> unresolved) {
        Map<String, Catalogue.Group> groupByHueId = new HashMap<>();
        groups.forEach(group -> groupByHueId.put(group.hueId(), group));
        List<Scene> routable = new ArrayList<>();
        Set<String> unroutableIds = new HashSet<>();
        for (Scene scene : view.scenes()) {
            if (scene.group() != null && groupByHueId.containsKey(scene.group().rid())) {
                routable.add(scene);
            } else {
                unroutableIds.add(HueIds.of(scene.id()));
                unresolved.add(new Catalogue.Unresolved(HueKinds.SCENES.value(), HueIds.of(scene.id()), NO_GROUP,
                    null));
            }
        }
        Map<String, String> pinned = new HashMap<>(pins.scenes());
        pinned.values().removeAll(unroutableIds);
        List<KeyResolver.Candidate> candidates = routable.stream().map(scene -> new KeyResolver.Candidate(
            HueIds.of(scene.id()), sceneKey(scene, groupByHueId.get(scene.group().rid())))).toList();
        KeyResolver.Result result = KeyResolver.resolve(HueKinds.SCENES, pinned, candidates);
        unresolved.addAll(result.unresolved());
        List<Catalogue.SceneEntry> scenes = new ArrayList<>();
        for (Scene scene : routable) {
            String key = result.keys().get(HueIds.of(scene.id()));
            if (key != null) {
                scenes.add(new Catalogue.SceneEntry(ResourceKey.of(key), HueIds.of(scene.id()), scene.id(),
                    name(scene.metadata()), groupByHueId.get(scene.group().rid()).resource(), level(scene),
                    result.pinned().contains(HueIds.of(scene.id()))));
            }
        }
        scenes.sort(Comparator.comparing(entry -> entry.key().value()));
        return scenes;
    }

    private static Optional<String> sceneKey(Scene scene, Catalogue.Group group) {
        return KeyDerivation.derive(name(scene.metadata())).map(part -> group.key().value() + "_" + part)
            .filter(ResourceKey::isValid);
    }

    /**
     * The scene's intended level: the mean brightness of its actions, an action that is off counting as 0 and one
     * with no brightness left out, to two decimal places.
     *
     * @param scene the scene
     * @return the mean, or null if no action gives a level
     */
    static Double level(Scene scene) {
        BigDecimal sum = BigDecimal.ZERO;
        int counted = 0;
        for (SceneAction action : scene.actions()) {
            Double brightness = brightnessOf(action);
            if (brightness != null) {
                sum = sum.add(BigDecimal.valueOf(brightness));
                counted++;
            }
        }
        if (counted == 0) {
            return null;
        }
        return sum.divide(BigDecimal.valueOf(counted), LEVEL_SCALE, RoundingMode.HALF_UP).doubleValue();
    }

    private static Double brightnessOf(SceneAction action) {
        if (action.action() == null) {
            return null;
        }
        if (action.action().on() != null && Boolean.FALSE.equals(action.action().on().on())) {
            return 0.0;
        }
        return action.action().dimming() == null ? null : action.action().dimming().brightness();
    }

    private static List<Catalogue.Group> inKind(List<Catalogue.Group> groups, ResourceKind kind) {
        return groups.stream().filter(group -> group.kind().equals(kind)).toList();
    }

    private static String name(Metadata metadata) {
        return DeviceText.sanitize(metadata == null ? null : metadata.name(), NAME_LENGTH);
    }
}
