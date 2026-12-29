package org.gregochr.home.sonos.config;

import static org.gregochr.home.platform.web.openapi.FieldSpec.bool;
import static org.gregochr.home.platform.web.openapi.FieldSpec.integer;
import static org.gregochr.home.platform.web.openapi.FieldSpec.object;
import static org.gregochr.home.platform.web.openapi.FieldSpec.string;
import static org.gregochr.home.platform.web.openapi.FieldSpec.strings;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.web.openapi.BodySpec;
import org.gregochr.home.platform.web.openapi.FieldSpec;
import org.gregochr.home.platform.web.openapi.ObjectSpec;
import org.gregochr.home.platform.web.openapi.StateSpec;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.room.SonosSettings;

/**
 * The request bodies and the state of sonos-service, for the OpenAPI document. They say what {@code docs/API.md}
 * says; the service's own code reads the bodies from JSON by hand, so nothing else checks these against the wire.
 */
final class SonosApiSchemas {

    private static final int MAX_MEMBERS = 32;
    private static final int MAX_URL = 2_048;
    private static final int MAX_RAMP_KEY = 64;
    private static final long MIN_RAMP_MS = 1_000;
    private static final long MAX_RAMP_MS = 14_400_000;

    private static final ObjectSpec VOLUME_REQUEST = ObjectSpec.of("VolumeRequest", volume().required())
        .example(Map.of("volume", 30));
    private static final ObjectSpec GROUP_REQUEST = ObjectSpec.of("GroupRequest",
        string("to").nullable().describe("The key of the room whose group to join; the default coordinator's "
            + "when absent"));
    private static final ObjectSpec FAVOURITE_REQUEST = ObjectSpec.of("FavouriteRequest", members(), volume()
        .nullable().describe("A volume to set on every room of the group before the audio starts"));
    private static final ObjectSpec STREAM_REQUEST = ObjectSpec.of("StreamRequest",
        string("url").required().maxLength(MAX_URL).describe("An http or https URL"),
        string("title").required().minLength(1).describe("What the speaker shows. Control characters are "
            + "removed and it is cut to 200 characters; it must not be blank after that"), members(),
        volume().nullable().describe("A volume to set on every room of the group before the audio starts"));

    private static final ObjectSpec MUSIC_ITEM = ObjectSpec.of("MusicItem",
        string("provider").required().oneOf(played().map(MusicItem.Provider::label).toArray(String[]::new))
            .describe("The music service"),
        string("type").required().oneOf(Stream.of(MusicItem.Type.values())
            .filter(type -> played().anyMatch(provider -> provider.has(type))).map(MusicItem.Type::label)
            .toArray(String[]::new)).describe("What kind of thing; each service has its own kinds"),
        string("id").required().describe("The service's id: 1 to 20 digits for an Apple Music album or track; pl. "
            + "and 1 to 64 letters, digits and dashes for a playlist; global_svc_ and 1 to 6 digits for a Global "
            + "Player station"));
    private static final ObjectSpec ITEM_REQUEST = ObjectSpec.of("ItemRequest",
        object("item", MUSIC_ITEM).nullable().describe("What to play; give this or link, not both"),
        string("link").nullable().maxLength(MAX_URL).describe("A share link (https://music.apple.com/...) instead "
            + "of item. The service never fetches it"),
        string("title").nullable().minLength(1).describe("What the speaker is given as the title. Control "
            + "characters are removed and it is cut to 200 characters; it must not be blank after that. Without "
            + "one a station is called by a favourite of it, else by its id"),
        bool("shuffle").nullable().describe("Shuffle on or off, keeping the repeat mode; absent leaves the "
            + "play mode as it is. Ignored for a station"),
        members(), volume().nullable().describe("A volume to set on every room of the group before the audio "
            + "starts")).example(Map.of("item", Map.of("provider", "apple-music", "type", "playlist", "id",
        "pl.0123456789abcdef0123456789abcdef"), "title", "Dinner"));

    private static final ObjectSpec RAMP_REQUEST = ObjectSpec.of("RampRequest",
        string("rampKey").required().minLength(1).maxLength(MAX_RAMP_KEY).describe("The client's key for the ramp: "
            + "letters, digits, dots, dashes and underscores. A re-post of a key with the same body while the ramp "
            + "is queued or running is the same ramp; the same key with another body replaces it"),
        string("curve").required().oneOf("cubic", "linear", "logarithmic", "wake")
            .describe("The shape of the fade"),
        volume("from").nullable().describe("The volume to start from; the room's own volume when the ramp starts "
            + "if absent. A startAt in the past needs it"),
        volume("to").required().describe("The volume to end on"),
        integer("durationMs").required().range(MIN_RAMP_MS, MAX_RAMP_MS).describe("How long the ramp lasts; the "
            + "service's home.ramps.max-duration may be lower"),
        FieldSpec.dateTime("startAt").nullable().describe("When the ramp starts, an RFC 3339 time with an offset; "
            + "when the request is accepted if absent. A past time resumes the ramp part-way along the curve"),
        bool("thenOff").nullable().describe("Pause the room when the ramp ends")).example(Map.of("rampKey",
        "sleep-1", "curve", "cubic", "to", 0, "durationMs", 600_000, "thenOff", true));

    private static final ObjectSpec TRACK = ObjectSpec.of("Track", string("title").nullable(),
        string("artist").nullable(), string("album").nullable());

    private SonosApiSchemas() {
    }

    /** The music services a speaker is asked to play from. */
    private static Stream<MusicItem.Provider> played() {
        return Stream.of(MusicItem.Provider.values()).filter(SpeakerItem::plays);
    }

    /**
     * The typed request body of each operation that takes one.
     *
     * @param room the path of the room resource
     * @return the bodies, keyed {@code "METHOD /path"}
     */
    static Map<String, BodySpec> bodies(String room) {
        return Map.of("PUT " + room + "/volume", BodySpec.required(VOLUME_REQUEST),
            "PUT " + room + "/group-volume", BodySpec.required(VOLUME_REQUEST),
            "POST " + room + "/group", BodySpec.optional(GROUP_REQUEST),
            "POST " + room + "/favourites/{alias}", BodySpec.optional(FAVOURITE_REQUEST),
            "POST " + room + "/stream", BodySpec.required(STREAM_REQUEST),
            "POST " + room + "/item", BodySpec.required(ITEM_REQUEST),
            "POST " + room + "/ramp", BodySpec.required(RAMP_REQUEST));
    }

    /**
     * The state of each kind of resource.
     *
     * @return the household's status first, then a room's: a state that has gone matches the room's schema
     */
    static List<StateSpec> states() {
        return List.of(StateSpec.reportedOnly(householdReported()), StateSpec.of(roomReported(), roomDesired()));
    }

    private static FieldSpec volume() {
        return volume("volume");
    }

    private static FieldSpec volume(String name) {
        return integer(name).range(0, SonosSettings.VOLUME_MAX);
    }

    private static FieldSpec members() {
        return strings("members").nullable().maxItems(MAX_MEMBERS).describe("The rooms to play on together with "
            + "this one; absent keeps the current grouping, empty means this room alone");
    }

    private static ObjectSpec roomReported() {
        return ObjectSpec.of("RoomReported",
            string("id").required().describe("The room's hashed id"),
            bool("online").required().describe("Commands to this room can work"),
            bool("apiDisabled").describe("The speaker refuses the service (already folded into online)"),
            string("coordinator").nullable().describe("The key of the group's coordinator"),
            strings("members").describe("Every room of the group, including this one, sorted by key"),
            string("playback").nullable().oneOf("PLAYING", "PAUSED", "STOPPED", "TRANSITIONING", "NO_MEDIA"),
            volume().nullable().describe("This room's own volume"),
            bool("muted").nullable().describe("This room's own speaker is muted"),
            bool("fixedVolume").nullable().describe("The room's output is fixed, so volume commands cannot "
                + "change it"),
            object("track", TRACK).nullable().describe("What the coordinator is playing"),
            string("source").nullable().oneOf("queue", "radio", "stream", "tv", "linein", "airplay", "connect",
                "none", "other").describe("What the coordinator plays from"),
            string("favourite").nullable().describe("The key of the favourite the room is loaded with"),
            object("item", MUSIC_ITEM).nullable().describe("The music item the room is loaded with, whichever app "
                + "started it; null after a restart until the speaker's first event, so no proof that a play worked"),
            string("streamTitle").nullable().describe("The title given to a stream started through the service"),
            string("art").nullable().describe("An opaque id of the artwork, also its ETag"),
            bool("gone").describe("Only when true: the speaker has left the household"))
            .describe("A room's reported state; a room that has gone is exactly id, online false and gone true");
    }

    private static ObjectSpec roomDesired() {
        ObjectSpec volumeFamily = ObjectSpec.of("VolumeDesired", volume());
        ObjectSpec groupingFamily = ObjectSpec.of("GroupingDesired",
            string("coordinator").nullable().describe("Null for a join, which wants no particular coordinator"),
            strings("members"));
        ObjectSpec muteFamily = ObjectSpec.of("MuteDesired", bool("muted"));
        return ObjectSpec.of("RoomDesired", object("volume", volumeFamily), object("grouping", groupingFamily),
            object("mute", muteFamily)).describe("One entry per command family still queued, running or settling");
    }

    private static ObjectSpec householdReported() {
        return ObjectSpec.of("HouseholdReported",
            string("id").nullable().describe("The household's hashed id, or null until one is chosen"),
            bool("online").required().describe("Any player is usable"),
            integer("playersFound").required().range(0, Integer.MAX_VALUE)
                .describe("How many visible players the last topology listed"),
            string("discovery").required().oneOf("ssdp", "mdns", "seed", "none"),
            bool("apiDisabled").required().describe("Any player refuses the service"),
            bool("eventsSilent").required().describe("A speaker subscription delivered no event"),
            strings("unresolved").required().describe("What matched nothing or collided, as kind/key labels"),
            string("relay").required().oneOf("on", "off", "unreachable").describe("The radio relay"))
            .describe("The service's status");
    }
}
