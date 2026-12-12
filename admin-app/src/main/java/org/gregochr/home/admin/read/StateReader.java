package org.gregochr.home.admin.read;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.databind.JsonNode;

/**
 * Reads {@code GET /v1/state} of each service as a tolerant reader (PLAN 3.1): over a Jackson tree, ignoring every
 * field it does not use, and taking a field that is missing or of another type as unknown for that resource only, so
 * one odd resource never costs the page the others. It reads the services' wire names itself and never uses
 * platform-core's {@code state} or {@code codec} types, so the pacts test something real. Text is cleaned and bounded
 * by {@link Fields}.
 *
 * <p>The only thing that fails a whole read is a body without a {@code resources} object.
 */
public final class StateReader {

    private static final String ROOMS = "rooms";
    private static final String ZONES = "zones";
    private static final String HOME = "home";
    private static final String HOUSEHOLD = "household";
    private static final String BRIDGE = "bridge";

    private StateReader() {
    }

    /** One resource of the state, split into its parts. */
    private record Resource(String kind, String key, JsonNode reported, JsonNode desired, String pending) {

        /** Splits a state entry, or answers null for a path that is not {@code kind/key} with a valid key. */
        static Resource of(Map.Entry<String, JsonNode> entry) {
            String path = entry.getKey();
            int slash = path.indexOf('/');
            if (slash == -1 || !ResourceKey.isValid(path.substring(slash + 1))) {
                return null;
            }
            JsonNode node = entry.getValue();
            return new Resource(path.substring(0, slash), path.substring(slash + 1), node.path("reported"),
                node.path("desired"), Fields.text(node, "pendingCommandId"));
        }

        boolean desiredPresent() {
            return desired.isObject() && !desired.isEmpty();
        }
    }

    /**
     * Reads sonos-service's state.
     *
     * @param root the parsed body
     * @return the rooms and the household's status, or why there are none
     */
    public static Read<SonosState> sonos(JsonNode root) {
        JsonNode resources = root.path("resources");
        if (!resources.isObject()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        SonosHome home = SonosHome.UNKNOWN;
        List<SonosRoom> rooms = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : resources.properties()) {
            Resource resource = Resource.of(entry);
            if (resource == null) {
                continue;
            }
            if (ROOMS.equals(resource.kind())) {
                rooms.add(room(resource));
            } else if (HOUSEHOLD.equals(resource.kind()) && HOME.equals(resource.key())) {
                home = new SonosHome(Fields.bool(resource.reported(), "online"), resource.pending());
            }
        }
        return new Read.Got<>(new SonosState(home, rooms));
    }

    /**
     * Reads hue-service's state.
     *
     * @param root the parsed body
     * @return the rooms, zones and the bridge's status, or why there are none
     */
    public static Read<HueState> hue(JsonNode root) {
        JsonNode resources = root.path("resources");
        if (!resources.isObject()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        HueHome home = HueHome.UNKNOWN;
        List<HueGroup> groups = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : resources.properties()) {
            Resource resource = Resource.of(entry);
            if (resource == null) {
                continue;
            }
            if (ROOMS.equals(resource.kind()) || ZONES.equals(resource.kind())) {
                groups.add(group(resource));
            } else if (BRIDGE.equals(resource.kind()) && HOME.equals(resource.key())) {
                home = new HueHome(Fields.bool(resource.reported(), "online"), resource.pending());
            }
        }
        return new Read.Got<>(new HueState(home, groups));
    }

    private static SonosRoom room(Resource resource) {
        JsonNode reported = resource.reported();
        JsonNode track = reported.path("track");
        return new SonosRoom(resource.key(), Fields.bool(reported, "online"), Fields.isTrue(reported, "gone"),
            Fields.bool(reported, "apiDisabled"), Fields.text(reported, "coordinator"),
            Fields.strings(reported, "members"), Fields.text(reported, "playback"), Fields.integer(reported, "volume"),
            Fields.bool(reported, "muted"), Fields.bool(reported, "fixedVolume"), Fields.text(track, "title"),
            Fields.text(track, "artist"), Fields.text(reported, "source"), Fields.text(reported, "favourite"),
            Fields.text(reported, "streamTitle"), Fields.integer(resource.desired().path("volume"), "volume"),
            resource.desiredPresent(), resource.pending(), artId(reported));
    }

    /** The art id, if it is the well-formed one the services make; anything else is no art. */
    private static String artId(JsonNode reported) {
        String art = Fields.text(reported, "art");
        return Checks.id(art) ? art : null;
    }

    private static HueGroup group(Resource resource) {
        JsonNode reported = resource.reported();
        JsonNode lighting = resource.desired().path("lighting");
        return new HueGroup(resource.kind(), resource.key(), Fields.bool(reported, "online"),
            Fields.isTrue(reported, "gone"), Fields.bool(reported, "on"), Fields.decimal(reported, "brightness"),
            Fields.text(reported, "activeScene"), Fields.bool(lighting, "on"), Fields.decimal(lighting, "brightness"),
            Fields.text(lighting, "activeScene"), resource.desiredPresent(), resource.pending());
    }
}
