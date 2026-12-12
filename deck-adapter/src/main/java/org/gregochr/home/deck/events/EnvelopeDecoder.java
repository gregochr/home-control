package org.gregochr.home.deck.events;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.json.Fields;
import org.gregochr.home.platform.core.json.Json;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a service's event envelope (PLAN 3.4) as a tree with Jackson 3, ignoring every field it does not need
 * (tolerant reader, PLAN 3.1). It reads the service's wire format on its own, never through the platform's codec, so
 * the pacts test the producer against a real reader. Nothing here logs a payload.
 *
 * <p>A payload it cannot read (not JSON, over the read limits, or without a {@code type}, an {@code epoch} or a
 * {@code seq}) decodes to nothing, which the caller treats as a break in the stream.
 */
public final class EnvelopeDecoder {

    /** The most characters one event may have: 1 MiB (STEP-5, "Parsing and decoding"). */
    private static final long MAX_DOCUMENT_CHARS = 1_048_576L;

    private static final int MAX_DEPTH = 32;

    private static final JsonMapper MAPPER = Json.mapper(MAX_DOCUMENT_CHARS, MAX_DEPTH);

    private final ViewReader views;

    /**
     * Creates a decoder for one service, whose resource paths decide which views are kept.
     *
     * @param service the service whose stream is decoded
     */
    public EnvelopeDecoder(ServiceName service) {
        this.views = new ViewReader(service);
    }

    /**
     * Decodes one event's data.
     *
     * @param payload the joined {@code data} lines of one event
     * @return the event, or empty if the payload cannot be read
     */
    public Optional<Envelope> decode(String payload) {
        try {
            return read(MAPPER.readTree(payload));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private Optional<Envelope> read(JsonNode root) {
        JsonNode epoch = root.path("epoch");
        JsonNode seq = root.path("seq");
        JsonNode type = root.path("type");
        if (!root.isObject() || !epoch.isString() || epoch.stringValue().isEmpty() || !seq.isIntegralNumber()
            || !seq.canConvertToLong() || seq.longValue() < 0 || !type.isString()) {
            return Optional.empty();
        }
        String epochText = epoch.stringValue();
        long seqNumber = seq.longValue();
        return switch (type.stringValue()) {
            case "snapshot" -> snapshot(epochText, seqNumber, root.path("data"));
            case "state" -> change(epochText, seqNumber, root);
            case "command" -> command(epochText, seqNumber, root);
            default -> Optional.of(new Envelope.Other(epochText, seqNumber));
        };
    }

    private Optional<Envelope> snapshot(String epoch, long seq, JsonNode data) {
        JsonNode resources = data.path("resources");
        if (!resources.isObject()) {
            return Optional.empty();
        }
        Map<String, View> kept = new LinkedHashMap<>();
        List<String> unexpected = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : resources.properties()) {
            views.read(entry.getKey(), entry.getValue()).ifPresent(read -> {
                kept.put(entry.getKey(), read.view());
                if (read.unexpectedShape()) {
                    unexpected.add(entry.getKey());
                }
            });
        }
        return Optional.of(new Envelope.Snapshot(epoch, seq, kept, unexpected));
    }

    private Optional<Envelope> change(String epoch, long seq, JsonNode root) {
        JsonNode resource = root.path("resource");
        if (!resource.isString()) {
            return Optional.empty();
        }
        String path = resource.stringValue();
        Optional<ViewReader.Read> read = views.read(path, root.path("data"));
        return Optional.of(new Envelope.Change(epoch, seq, path, read.map(ViewReader.Read::view).orElse(null),
            read.map(ViewReader.Read::unexpectedShape).orElse(false)));
    }

    private static Optional<Envelope> command(String epoch, long seq, JsonNode root) {
        JsonNode data = root.path("data");
        JsonNode problem = data.path("problem");
        CommandOutcome outcome = new CommandOutcome(Fields.text(root, "resource"), Fields.text(data, "command"),
            Fields.text(data, "status"), Fields.text(problem, "type"), Fields.text(data, "clientId"),
            instant(data, "finishedAt"));
        return Optional.of(new Envelope.CommandEvent(epoch, seq, outcome));
    }

    private static Instant instant(JsonNode parent, String name) {
        String text = Fields.text(parent, name);
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
