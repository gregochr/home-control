package org.gregochr.home.hue.catalogue;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKind;

/**
 * The body of {@code GET /v1/catalogue}: every room, zone, scene and light, by key, with the opaque id a pin names.
 * It never carries a raw Hue id. A client that sees something it does not know ignores it (PLAN 3.1).
 *
 * @param rooms the rooms
 * @param zones the zones
 * @param scenes the scenes
 * @param lights the lights
 * @param unresolved what has no usable key, and the pins that matched nothing
 */
public record CatalogueBody(List<GroupBody> rooms, List<GroupBody> zones, List<SceneBody> scenes,
        List<LightBody> lights, List<UnresolvedBody> unresolved) {

    /**
     * A room or zone.
     *
     * @param key its key
     * @param id its opaque id
     * @param name its name
     * @param lights the keys of its lights
     * @param pinned true if its key came from a pin
     */
    public record GroupBody(String key, String id, String name, List<String> lights,
            boolean pinned) {
    }

    /**
     * A scene.
     *
     * @param key its key
     * @param id its opaque id
     * @param name its name
     * @param group the room or zone it belongs to, such as {@code rooms/front_room}
     * @param level the mean brightness of its actions in percent, or null
     * @param pinned true if its key came from a pin
     */
    public record SceneBody(String key, String id, String name, String group, Double level,
            boolean pinned) {
    }

    /**
     * A light.
     *
     * @param key its key
     * @param id its opaque id
     * @param name its name
     * @param rooms the rooms that hold it, such as {@code rooms/front_room}
     * @param zones the zones that hold it, such as {@code zones/desk}
     * @param capabilities {@code dimming}, {@code colour_temperature}, {@code colour}, {@code gradient},
     *     {@code effects}
     * @param pinned true if its key came from a pin
     */
    public record LightBody(String key, String id, String name, List<String> rooms, List<String> zones,
            List<String> capabilities, boolean pinned) {
    }

    /**
     * Something with no usable key.
     *
     * @param kind the kind, such as {@code scenes}
     * @param id the resource's opaque id (for a pin, the id it names)
     * @param reason {@code collision}, {@code no-key}, {@code no-group} or {@code pin-unmatched}
     * @param key the pinned key, present only for {@code pin-unmatched}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UnresolvedBody(String kind, String id, String reason, String key) {
    }

    /**
     * Shapes a catalogue for the API.
     *
     * @param catalogue the catalogue
     * @return the body
     */
    public static CatalogueBody of(Catalogue catalogue) {
        return new CatalogueBody(catalogue.rooms().stream().map(CatalogueBody::group).toList(),
            catalogue.zones().stream().map(CatalogueBody::group).toList(),
            catalogue.scenes().stream().map(scene -> new SceneBody(scene.key().value(), scene.id(), scene.name(),
                scene.group().path(), scene.level(), scene.pinned())).toList(),
            catalogue.lights().stream().map(CatalogueBody::light).toList(),
            catalogue.unresolved().stream().map(entry -> new UnresolvedBody(entry.kind(), entry.id(), entry.reason(),
                entry.key())).toList());
    }

    private static GroupBody group(Catalogue.Group group) {
        return new GroupBody(group.key().value(), group.id(), group.name(), group.lights(), group.pinned());
    }

    private static LightBody light(Catalogue.LightEntry light) {
        return new LightBody(light.key().value(), light.id(), light.name(), paths(light, HueKinds.ROOMS),
            paths(light, HueKinds.ZONES), light.capabilities(), light.pinned());
    }

    private static List<String> paths(Catalogue.LightEntry light, ResourceKind kind) {
        return light.groups().stream().filter(group -> group.kind().equals(kind)).map(ResourceId::path).toList();
    }
}
