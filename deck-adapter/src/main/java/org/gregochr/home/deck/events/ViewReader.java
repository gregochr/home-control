package org.gregochr.home.deck.events;

import java.util.Objects;
import java.util.Optional;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.databind.JsonNode;

/**
 * Reads one resource's state ({@code reported}, {@code desired}, {@code pendingCommandId}) into the view its path
 * calls for, in the services' wire names. The path decides the view: a path of a kind the adapter does not keep has
 * no view. Availability is read from the platform's two members of {@code reported}, {@code online} and
 * {@code gone}, and nothing else: each service folds its own vetoes into {@code online} (PLAN 3.4). The
 * service-status resource is the one with the key {@code home}, in the kind the service names for it. A resource
 * whose {@code reported} is neither an object nor null is not a break in the stream: its view is all unknown, and
 * the reader says so.
 */
final class ViewReader {

    /** What was read: the view, and whether the state had an unexpected shape. */
    record Read(View view, boolean unexpectedShape) {
    }

    private static final String HOME = "home";

    private final ServiceName service;

    ViewReader(ServiceName service) {
        this.service = service;
    }

    /**
     * Reads a resource.
     *
     * @param path the resource path, such as {@code rooms/lounge}
     * @param state the resource's state node
     * @return the view, or empty for a path the adapter does not keep
     */
    Optional<Read> read(String path, JsonNode state) {
        Kind kind = kindOf(path);
        if (kind == null) {
            return Optional.empty();
        }
        JsonNode reported = state.path("reported");
        boolean unexpected = !state.isObject() || !(reported.isObject() || reported.isNull()
            || reported.isMissingNode());
        JsonNode desired = state.path("desired");
        View view = switch (kind) {
            case HUE_GROUP -> hueGroup(reported, desired);
            case HUE_HOME -> new HueHomeView(Fields.bool(reported, "online"));
            case SONOS_ROOM -> sonosRoom(reported, desired);
            case SONOS_HOME -> new SonosHomeView(Fields.bool(reported, "online"));
            case MUSIC_ENTRY -> musicEntry(reported);
            case MUSIC_HOME -> new MusicHomeView(Fields.bool(reported, "online"), Fields.text(reported, "list"));
        };
        return Optional.of(new Read(view, unexpected));
    }

    private enum Kind {
        HUE_GROUP, HUE_HOME, SONOS_ROOM, SONOS_HOME, MUSIC_ENTRY, MUSIC_HOME
    }

    private Kind kindOf(String path) {
        int slash = path.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        String head = path.substring(0, slash);
        String key = path.substring(slash + 1);
        return switch (service) {
            case HUE -> hueKind(head, key);
            case SONOS -> sonosKind(head, key);
            case MUSIC -> musicKind(head, key);
        };
    }

    private static Kind musicKind(String head, String key) {
        if ("library".equals(head) && HOME.equals(key)) {
            return Kind.MUSIC_HOME;
        }
        return "entries".equals(head) && ResourceKey.isValid(key) ? Kind.MUSIC_ENTRY : null;
    }

    private static View musicEntry(JsonNode reported) {
        JsonNode shuffle = reported.path("shuffle");
        boolean readable = shuffle.isBoolean() || shuffle.isNull() || shuffle.isMissingNode();
        return new MusicEntryView(Fields.isTrue(reported, "gone"), Fields.text(reported, "name"),
            readable ? item(reported.path("item")) : null, Fields.bool(reported, "shuffle"));
    }

    private static Kind hueKind(String head, String key) {
        if ("bridge".equals(head) && HOME.equals(key)) {
            return Kind.HUE_HOME;
        }
        boolean group = "rooms".equals(head) || "zones".equals(head);
        return group && ResourceKey.isValid(key) ? Kind.HUE_GROUP : null;
    }

    private static Kind sonosKind(String head, String key) {
        if ("household".equals(head) && HOME.equals(key)) {
            return Kind.SONOS_HOME;
        }
        return "rooms".equals(head) && ResourceKey.isValid(key) ? Kind.SONOS_ROOM : null;
    }

    private static View hueGroup(JsonNode reported, JsonNode desired) {
        JsonNode lighting = desired.path("lighting");
        boolean present = lighting.isObject();
        JsonNode wanted = lighting;
        return new HueGroupView(Fields.bool(reported, "online"), Fields.isTrue(reported, "gone"),
            Fields.bool(reported, "on"), Fields.decimal(reported, "brightness"),
            Fields.text(reported, "activeScene"), Fields.bool(wanted, "on"), Fields.decimal(wanted, "brightness"),
            Fields.text(wanted, "activeScene"), present);
    }

    private static View sonosRoom(JsonNode reported, JsonNode desired) {
        JsonNode track = reported.path("track");
        JsonNode volume = desired.path("volume");
        JsonNode grouping = desired.path("grouping");
        JsonNode mute = desired.path("mute");
        return new SonosRoomView(Fields.bool(reported, "online"), Fields.isTrue(reported, "gone"),
            Fields.text(reported, "playback"), Fields.integer(reported, "volume"),
            Fields.bool(reported, "fixedVolume"), Fields.strings(reported, "members"),
            Fields.text(track, "title"), Fields.text(track, "artist"), Fields.text(reported, "streamTitle"),
            Fields.text(reported, "favourite"), item(reported.path("item")),
            Fields.integer(volume, "volume"), Fields.strings(grouping, "members"),
            Fields.bool(reported, "muted"), Fields.bool(mute, "muted"));
    }

    /** The item only if it is one: it is not a resource key, so it is checked against the provider's patterns. */
    private static MusicItem item(JsonNode item) {
        String id = Objects.requireNonNullElse(Fields.text(item, "id"), "");
        return MusicItem.Provider.of(Fields.text(item, "provider")).flatMap(provider -> MusicItem.Type
                .of(Fields.text(item, "type"))
                .filter(type -> MusicItem.isId(provider, type, id))
                .map(type -> new MusicItem(provider, type, id)))
            .orElse(null);
    }
}
