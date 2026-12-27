package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.room.SonosProblems;
import org.gregochr.home.sonos.room.SonosSettings;
import tools.jackson.databind.JsonNode;

/** The rules for request bodies. Anything that breaks one is a 400 at enqueue. */
public final class Validation {

    private static final String VOLUME = "volume";
    private static final int MAX_MEMBERS = 32;

    private Validation() {
    }

    /**
     * Reads the volume of {@code {"volume": n}}, where {@code n} is a JSON integer from 0 to 100. A string, a
     * fraction, a missing volume and any other body shape are refused; unknown fields are ignored.
     *
     * @param body the parsed body, or null if there was none
     * @return the volume
     */
    public static int volume(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw SonosProblems.invalid("The body must be a JSON object such as {\"volume\": 30}");
        }
        JsonNode value = body.get(VOLUME);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()
            || value.intValue() < 0 || value.intValue() > SonosSettings.VOLUME_MAX) {
            throw SonosProblems.invalid("volume must be an integer from 0 to " + SonosSettings.VOLUME_MAX);
        }
        return value.intValue();
    }

    /**
     * Reads the optional {@code to} of a group request.
     *
     * @param body the parsed body, or null if there was none
     * @return the key, or null if the body names none
     */
    public static String to(JsonNode body) {
        JsonNode to = field(body, "to");
        if (to == null) {
            return null;
        }
        if (!to.isString()) {
            throw SonosProblems.invalid("to must be a room key");
        }
        return to.stringValue();
    }

    /**
     * Reads the optional {@code members} of a play request: absent or null keeps the grouping, otherwise an array
     * of at most {@value #MAX_MEMBERS} strings.
     *
     * @param body the parsed body, or null if there was none
     * @return the keys as given, or null to keep the grouping
     */
    public static List<String> members(JsonNode body) {
        JsonNode members = field(body, "members");
        if (members == null) {
            return null;
        }
        if (!members.isArray() || members.size() > MAX_MEMBERS) {
            throw SonosProblems.invalid("members must be an array of at most " + MAX_MEMBERS + " room keys");
        }
        List<String> keys = new ArrayList<>();
        for (JsonNode member : members) {
            if (!member.isString()) {
                throw SonosProblems.invalid("members must be an array of room keys");
            }
            keys.add(member.stringValue());
        }
        return keys;
    }

    /**
     * Reads the optional {@code volume} of a play request.
     *
     * @param body the parsed body, or null if there was none
     * @return a volume from 0 to 100, or null if the body names none
     */
    public static Integer optionalVolume(JsonNode body) {
        JsonNode volume = field(body, VOLUME);
        if (volume == null) {
            return null;
        }
        if (!volume.isIntegralNumber() || !volume.canConvertToInt() || volume.intValue() < 0
            || volume.intValue() > SonosSettings.VOLUME_MAX) {
            throw SonosProblems.invalid("volume must be an integer from 0 to " + SonosSettings.VOLUME_MAX);
        }
        return volume.intValue();
    }

    /**
     * Reads and checks the {@code url} and {@code title} of a play-a-stream body.
     *
     * @param body the parsed body
     * @return the stream to play
     */
    public static StreamTarget stream(JsonNode body) {
        return StreamUrls.target(text(body, "url"), text(body, "title"));
    }

    /**
     * Reads and checks a play-an-item body: its {@code item} or {@code link}, and its {@code title}.
     *
     * @param body the parsed body
     * @return the item to play
     */
    public static ItemTarget item(JsonNode body) {
        return ItemRequests.target(body);
    }

    /**
     * Refuses {@code shuffle} on a play that is not of an item, so that a caller is not left thinking it was done.
     *
     * @param body the parsed body, or null if there was none
     */
    static void noShuffle(JsonNode body) {
        if (field(body, "shuffle") != null) {
            throw SonosProblems.invalid("shuffle is taken only by a play of an item");
        }
    }

    /**
     * The command of a play of an item, once the body, members and volume have been read.
     *
     * @param target what to play
     * @param members the rooms to group with, or null
     * @param volume the volume to set first, or null
     * @return the command
     */
    static PlaySpec itemSpec(ItemTarget target, List<String> members, Integer volume) {
        return new ItemSpec(target, members, volume);
    }

    /**
     * Names a room key in an error without repeating one that is not a valid key.
     *
     * @param key a member key from a body
     * @return the key, or a placeholder if it could not be a key
     */
    public static String keyForError(String key) {
        return ResourceKey.isValid(key) ? key : "<invalid>";
    }

    /**
     * Reads a required string field of a body.
     *
     * @param body the parsed body
     * @param name the field
     * @return the text
     */
    public static String text(JsonNode body, String name) {
        JsonNode field = field(body, name);
        if (field == null || !field.isString()) {
            throw SonosProblems.invalid(name + " must be a string");
        }
        return field.stringValue();
    }

    static JsonNode field(JsonNode body, String name) {
        if (body == null || body.isNull() || body.isMissingNode()) {
            return null;
        }
        if (!body.isObject()) {
            throw SonosProblems.invalid("The body must be a JSON object");
        }
        JsonNode field = body.get(name);
        return field == null || field.isNull() ? null : field;
    }
}
