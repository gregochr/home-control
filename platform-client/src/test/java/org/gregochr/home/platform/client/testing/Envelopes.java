package org.gregochr.home.platform.client.testing;

import java.util.StringJoiner;

/**
 * Event envelopes in the services' real wire shape (what {@code EventCodec} writes), with placeholder rooms and
 * values only: {@code type, service, resource, seq, epoch, ts, data}. Tests build streams from these.
 */
public final class Envelopes {

    /** A Hue room that is on at 80 percent with a scene active. */
    public static final String HUE_LIT = "{\"online\":true,\"on\":true,\"brightness\":80.0,"
        + "\"activeScene\":\"lounge_relax\",\"snapshotAt\":null}";

    /** A Hue room that is off. */
    public static final String HUE_DARK = "{\"online\":true,\"on\":false,\"brightness\":0.0,\"snapshotAt\":null}";

    /** Hue's bridge status. */
    public static final String HUE_HOME = "{\"online\":true,\"tlsFailed\":false,\"on\":true,\"unresolved\":[]}";

    /** A Sonos room that is playing. */
    public static final String SONOS_PLAYING = "{\"online\":true,\"apiDisabled\":false,\"coordinator\":\"lounge\","
        + "\"members\":[\"lounge\"],\"playback\":\"PLAYING\",\"volume\":20,\"muted\":false,\"fixedVolume\":false,"
        + "\"track\":{\"title\":\"Song\",\"artist\":\"Band\"},\"source\":\"queue\"}";

    /** Sonos's household status. */
    public static final String SONOS_HOME = "{\"online\":true,\"playersFound\":1,\"discovery\":\"ssdp\","
        + "\"apiDisabled\":false,\"eventsSilent\":false,\"unresolved\":[]}";

    private Envelopes() {
    }

    /** One resource of a snapshot: {@code "path":{reported, desired, pendingCommandId}}. */
    public static String resource(String path, String reported, String desired) {
        return "\"" + path + "\":" + stateJson(reported, desired);
    }

    /** One resource's state: {@code {"reported":…,"desired":…,"pendingCommandId":null,"ramp":null}}. */
    public static String stateJson(String reported, String desired) {
        return "{\"reported\":" + reported + ",\"desired\":" + desired + ",\"pendingCommandId\":null,\"ramp\":null}";
    }

    /** A snapshot of the given resources (each from {@link #resource}). */
    public static String snapshot(String service, String epoch, long seq, String... resources) {
        StringJoiner joined = new StringJoiner(",", "{", "}");
        for (String resource : resources) {
            joined.add(resource);
        }
        return envelope("snapshot", service, null, epoch, seq, "{\"resources\":" + joined + "}");
    }

    /** A state event for one resource. */
    public static String state(String service, String epoch, long seq, String path, String reported,
            String desired) {
        return envelope("state", service, path, epoch, seq, stateJson(reported, desired));
    }

    /** What a command event says besides where it ran. */
    public record Cmd(String command, String status, String clientId, String problemType, String finishedAt) {
    }

    /** A command event. */
    public static String command(String service, String epoch, long seq, String path, Cmd cmd) {
        String problem = cmd.problemType() == null ? "" : ",\"problem\":{\"type\":\"" + cmd.problemType() + "\"}";
        return envelope("command", service, path, epoch, seq, "{\"commandId\":\"c-1\",\"command\":\""
            + cmd.command() + "\",\"status\":\"" + cmd.status() + "\"" + problem + ",\"clientId\":\""
            + cmd.clientId() + "\",\"finishedAt\":\"" + cmd.finishedAt() + "\"}");
    }

    /** An occurrence event, which the adapter ignores. */
    public static String occurrence(String service, String epoch, long seq) {
        return envelope("occurrence", service, null, epoch, seq, "{\"kind\":\"catalogue-changed\"}");
    }

    /** An envelope around the given data. */
    public static String envelope(String type, String service, String path, String epoch, long seq, String data) {
        String resource = path == null ? "" : "\"resource\":\"" + path + "\",";
        return "{\"type\":\"" + type + "\",\"service\":\"" + service + "\"," + resource + "\"seq\":" + seq
            + ",\"epoch\":\"" + epoch + "\",\"ts\":\"2026-12-05T10:00:00.000Z\",\"data\":" + data + "}";
    }

    /** The SSE text of one event whose {@code id} is {@code <epoch>-<seq>}. */
    public static String frame(String epoch, long seq, String json) {
        return "id: " + epoch + "-" + seq + "\ndata: " + json + "\n\n";
    }
}
