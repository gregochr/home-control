package org.gregochr.home.admin.read;

import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.databind.JsonNode;

/**
 * Reads each service's status resource out of {@code GET /v1/state} for the health cards, as a tolerant reader: a
 * member that is missing or of another type is unknown, and a state with no status resource is {@code UNKNOWN}.
 * Like {@link StateReader} it needs a {@code resources} object.
 */
public final class StatusReader {

    private StatusReader() {
    }

    /**
     * Reads sonos-service's {@code household/home}.
     *
     * @param root the parsed state body
     * @return the status, or why there is none
     */
    public static Read<SonosStatus> sonos(JsonNode root) {
        JsonNode resources = root.path("resources");
        if (!resources.isObject()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        JsonNode home = resources.path("household/home");
        if (!home.isObject()) {
            return new Read.Got<>(SonosStatus.UNKNOWN);
        }
        JsonNode reported = home.path("reported");
        return new Read.Got<>(new SonosStatus(Fields.bool(reported, "online"),
            Fields.integer(reported, "playersFound"), Fields.text(reported, "discovery"),
            Fields.bool(reported, "apiDisabled"), Fields.bool(reported, "eventsSilent"), count(reported)));
    }

    /**
     * Reads hue-service's {@code bridge/home}.
     *
     * @param root the parsed state body
     * @return the status, or why there is none
     */
    public static Read<HueStatus> hue(JsonNode root) {
        JsonNode resources = root.path("resources");
        if (!resources.isObject()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        JsonNode home = resources.path("bridge/home");
        if (!home.isObject()) {
            return new Read.Got<>(HueStatus.UNKNOWN);
        }
        JsonNode reported = home.path("reported");
        return new Read.Got<>(new HueStatus(Fields.bool(reported, "online"), Fields.bool(reported, "tlsFailed"),
            Fields.bool(reported, "keyRejected"), count(reported)));
    }

    private static Integer count(JsonNode reported) {
        JsonNode unresolved = reported.path("unresolved");
        return unresolved.isArray() ? unresolved.size() : null;
    }
}
