package org.gregochr.home.hue.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Builds a {@link CacheView} from the resource trees: it maps each tree to its record and resolves group
 * membership. A resource that does not fit its record is left out and logged, so one odd resource cannot hide the
 * rest.
 */
final class CacheViews {

    private static final Logger LOG = LoggerFactory.getLogger(CacheViews.class);

    private final ObjectMapper mapper;

    CacheViews(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    CacheView build(Map<String, Map<String, JsonNode>> trees) {
        List<Room> rooms = read(trees, ResourceTypes.ROOM, Room.class);
        List<Zone> zones = read(trees, ResourceTypes.ZONE, Zone.class);
        List<Device> devices = read(trees, ResourceTypes.DEVICE, Device.class);
        List<GroupedLight> groupedLights = read(trees, ResourceTypes.GROUPED_LIGHT, GroupedLight.class);
        List<BridgeResource> bridges = read(trees, ResourceTypes.BRIDGE, BridgeResource.class);

        Map<String, List<ResourceRef>> children = new HashMap<>();
        rooms.forEach(room -> children.put(room.id(), room.children()));
        zones.forEach(zone -> children.put(zone.id(), zone.children()));
        Map<String, List<ResourceRef>> servicesOfDevice = new HashMap<>();
        devices.forEach(device -> servicesOfDevice.put(device.id(), device.services()));

        return new CacheView(new CacheView.Contents(rooms, zones,
            read(trees, ResourceTypes.SCENE, Scene.class), read(trees, ResourceTypes.LIGHT, Light.class),
            byOwner(groupedLights), lightsByGroup(children, servicesOfDevice),
            bridges.isEmpty() ? null : bridges.get(0)));
    }

    private static Map<String, GroupedLight> byOwner(List<GroupedLight> groupedLights) {
        Map<String, GroupedLight> byOwner = new HashMap<>();
        for (GroupedLight groupedLight : groupedLights) {
            if (groupedLight.owner() != null) {
                byOwner.put(groupedLight.owner().rid(), groupedLight);
            }
        }
        return Map.copyOf(byOwner);
    }

    private static Map<String, Set<String>> lightsByGroup(Map<String, List<ResourceRef>> children,
            Map<String, List<ResourceRef>> servicesOfDevice) {
        Map<String, Set<String>> lightsByGroup = new HashMap<>();
        children.forEach((groupId, members) -> {
            Set<String> lights = new HashSet<>();
            for (ResourceRef member : members) {
                if (ResourceTypes.LIGHT.equals(member.rtype())) {
                    lights.add(member.rid());
                } else if (ResourceTypes.DEVICE.equals(member.rtype())) {
                    for (ResourceRef service : servicesOfDevice.getOrDefault(member.rid(), List.of())) {
                        if (ResourceTypes.LIGHT.equals(service.rtype())) {
                            lights.add(service.rid());
                        }
                    }
                }
            }
            lightsByGroup.put(groupId, Set.copyOf(lights));
        });
        return Map.copyOf(lightsByGroup);
    }

    private <T> List<T> read(Map<String, Map<String, JsonNode>> trees, String type, Class<T> record) {
        List<T> read = new ArrayList<>();
        for (JsonNode tree : trees.getOrDefault(type, Map.of()).values()) {
            try {
                read.add(mapper.treeToValue(tree, record));
            } catch (JacksonException e) {
                LOG.warn("A {} from the bridge does not have the expected shape and was left out", type);
            }
        }
        return List.copyOf(read);
    }
}
