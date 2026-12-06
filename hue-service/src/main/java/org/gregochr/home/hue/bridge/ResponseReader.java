package org.gregochr.home.hue.bridge;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Turns a complete HTTP response into a typed result. A 503 means the bridge is booting and a 429 means slow down.
 * Any non-empty {@code errors[]} is a {@link BridgeErrors}, whatever the status (the bridge answers 200 and 207
 * with errors), and so is any other non-2xx status, with or without a body.
 */
final class ResponseReader {

    private static final int BOOTING = 503;
    private static final int TOO_MANY_REQUESTS = 429;

    private final ObjectMapper mapper;

    ResponseReader(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    BridgeResult<JsonNode> read(int status, byte[] body) {
        if (status == BOOTING) {
            return new Unreachable<>(Reason.BOOTING);
        }
        if (status == TOO_MANY_REQUESTS) {
            return new RateLimited<>();
        }
        JsonNode root = parse(body);
        List<String> errors = descriptions(root);
        if (!errors.isEmpty()) {
            return new BridgeErrors<>(status, errors);
        }
        if (status < 200 || status > 299) {
            return new BridgeErrors<>(status, List.of());
        }
        if (root == null) {
            return new BridgeErrors<>(status, List.of("The response was not valid JSON"));
        }
        return new Ok<>(root);
    }

    private JsonNode parse(byte[] body) {
        if (body.length == 0) {
            return null;
        }
        try {
            JsonNode root = mapper.readTree(body);
            return root.isObject() ? root : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    private static List<String> descriptions(JsonNode root) {
        List<String> found = new ArrayList<>();
        if (root != null) {
            for (JsonNode error : root.path("errors")) {
                found.add(error.path("description").asString(""));
            }
        }
        return found;
    }
}
