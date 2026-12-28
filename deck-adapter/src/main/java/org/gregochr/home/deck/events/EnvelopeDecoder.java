package org.gregochr.home.deck.events;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.client.follow.StreamEvent;
import org.gregochr.home.platform.core.json.Fields;
import org.gregochr.home.platform.core.json.Json;
import org.gregochr.home.platform.core.text.DeviceText;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads what the adapter needs of a followed event's {@code data} (PLAN 3.4), ignoring every field it does not need
 * (tolerant reader, PLAN 3.1). The follower has already checked the header, that a snapshot has its resources and
 * that a state names its resource. Nothing here logs a payload.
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
     * Decodes one event.
     *
     * @param event the event as the follower hands it over
     * @return the event as the adapter reads it
     */
    public Envelope decode(StreamEvent event) {
        String epoch = event.epoch();
        long seq = event.seq();
        return switch (event.type()) {
            case "snapshot" -> snapshot(epoch, seq, MAPPER.readTree(event.data()));
            case "state" -> change(epoch, seq, event.resource(), MAPPER.readTree(event.data()));
            case "command" -> command(event, MAPPER.readTree(event.data()));
            default -> new Envelope.Other(epoch, seq);
        };
    }

    private Envelope snapshot(String epoch, long seq, JsonNode data) {
        Map<String, View> kept = new LinkedHashMap<>();
        List<String> unexpected = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : data.path("resources").properties()) {
            views.read(entry.getKey(), entry.getValue()).ifPresent(read -> {
                kept.put(entry.getKey(), read.view());
                if (read.unexpectedShape()) {
                    unexpected.add(entry.getKey());
                }
            });
        }
        return new Envelope.Snapshot(epoch, seq, kept, unexpected);
    }

    private Envelope change(String epoch, long seq, String path, JsonNode data) {
        Optional<ViewReader.Read> read = views.read(path, data);
        return new Envelope.Change(epoch, seq, path, read.map(ViewReader.Read::view).orElse(null),
            read.map(ViewReader.Read::unexpectedShape).orElse(false));
    }

    private static Envelope command(StreamEvent event, JsonNode data) {
        JsonNode problem = data.path("problem");
        String resource = event.resource() == null ? null : DeviceText.sanitize(event.resource(), Fields.TEXT_MAX);
        CommandOutcome outcome = new CommandOutcome(resource, Fields.text(data, "command"),
            Fields.text(data, "status"), Fields.text(problem, "type"), Fields.text(data, "clientId"),
            instant(data, "finishedAt"));
        return new Envelope.CommandEvent(event.epoch(), event.seq(), outcome);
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
