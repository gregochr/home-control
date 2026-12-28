package org.gregochr.home.platform.client.follow;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;

import org.gregochr.home.platform.core.json.Json;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the header of a service's event envelope (PLAN 3.4) with Jackson 3, ignoring every field it does not need
 * (tolerant reader, PLAN 3.1), and keeps the {@code data} member as text. It reads the service's wire format on its
 * own, never through the platform's codec, so the pacts test the producer against a real reader. Nothing here logs a
 * payload.
 *
 * <p>A payload it cannot read (not JSON, over the read limits, without a {@code type}, an {@code epoch} or a
 * {@code seq}, a snapshot without {@code data.resources} or a state without a {@code resource}) reads as nothing,
 * which the caller treats as a break in the stream.
 */
public final class EventReader {

    /** The most characters one event may have unless the caller says otherwise: 1 MiB (STEP-5). */
    private static final long DEFAULT_MAX_CHARS = 1_048_576L;

    private static final String SNAPSHOT = "snapshot";

    private final String service;
    private final boolean headerOnly;
    private final JsonMapper mapper;

    /**
     * Creates a reader for one service that reads each event whole, to the usual limits.
     *
     * @param service the name put in each event
     */
    public EventReader(String service) {
        this(service, DEFAULT_MAX_CHARS, EventReading.CHECKED);
    }

    /**
     * Creates a reader for one service.
     *
     * @param service the name put in each event
     * @param maxChars the most characters one payload may have
     * @param reading how much of it is read
     */
    public EventReader(String service, long maxChars, EventReading reading) {
        this.service = service;
        this.headerOnly = reading.headerOnly();
        this.mapper = headerOnly ? Json.unjudging(maxChars) : Json.mapper(maxChars, reading.maxDepth());
    }

    /**
     * Reads one event's payload.
     *
     * @param payload the joined {@code data} lines of one event
     * @param id the id to put in the event
     * @return the event, or empty if the payload cannot be read
     */
    public Optional<StreamEvent> read(String payload, String id) {
        try {
            return headerOnly ? scanned(payload, id) : read(mapper.readTree(payload), payload, id);
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private Optional<StreamEvent> read(JsonNode root, String payload, String id) {
        if (!hasHeader(root) || !hasShape(root)) {
            return Optional.empty();
        }
        String kind = root.path("type").stringValue();
        JsonNode resource = root.path("resource");
        boolean named = !SNAPSHOT.equals(kind) && resource.isString();
        return Optional.of(new StreamEvent(kind, service, root.path("epoch").stringValue(),
            root.path("seq").longValue(), instant(root.path("ts").isString() ? root.path("ts").stringValue() : null),
            named ? resource.stringValue() : null, id, data(payload)));
    }

    /** The header alone, read as it streams past; a snapshot's resources are for its handler to judge. */
    private Optional<StreamEvent> scanned(String payload, String id) {
        EnvelopeScan scan = EnvelopeScan.of(mapper, payload);
        if (scan == null || scan.type() == null || scan.epoch() == null || scan.epoch().isEmpty() || scan.seq() < 0
                || "state".equals(scan.type()) && scan.resource() == null) {
            return Optional.empty();
        }
        String resource = SNAPSHOT.equals(scan.type()) ? null : scan.resource();
        return Optional.of(new StreamEvent(scan.type(), service, scan.epoch(), scan.seq(), instant(scan.ts()),
            resource, id, scan.from() < 0 ? "null" : compact(payload.substring(scan.from(), scan.to()))));
    }

    private String data(String payload) {
        EnvelopeScan scan = EnvelopeScan.of(mapper, payload);
        return scan == null || scan.from() < 0 ? "null" : compact(payload.substring(scan.from(), scan.to()));
    }

    private static boolean hasHeader(JsonNode root) {
        JsonNode epoch = root.path("epoch");
        JsonNode seq = root.path("seq");
        return root.isObject() && epoch.isString() && !epoch.stringValue().isEmpty() && seq.isIntegralNumber()
            && seq.canConvertToLong() && seq.longValue() >= 0 && root.path("type").isString();
    }

    /** A snapshot has its resources and a state names its resource; other types have no shape to check. */
    private static boolean hasShape(JsonNode root) {
        return switch (root.path("type").stringValue()) {
            case SNAPSHOT -> root.path("data").path("resources").isObject();
            case "state" -> root.path("resource").isString();
            default -> true;
        };
    }

    private static Instant instant(String ts) {
        if (ts == null) {
            return null;
        }
        try {
            return Instant.parse(ts);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Takes out the white space between a JSON text's tokens. */
    private static String compact(String json) {
        StringBuilder out = new StringBuilder(json.length());
        boolean inString = false;
        boolean escaped = false;
        for (int index = 0; index < json.length(); index++) {
            char next = json.charAt(index);
            if (inString) {
                inString = escaped || next != '"';
                escaped = !escaped && next == '\\';
                out.append(next);
            } else if (next > ' ') {
                inString = next == '"';
                out.append(next);
            }
        }
        return out.toString();
    }
}
