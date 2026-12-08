package org.gregochr.home.deck.events;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * The adapter's own Jackson 3 mapper, with the read limits of STEP-5 ("Parsing and decoding"): a document of at most
 * 1 MiB nested at most 32 deep. It is the tolerant reader: unknown properties are ignored everywhere.
 */
final class Json {

    /** What a field that is not an object reads as: every accessor on it answers "unknown". */
    static final JsonNode EMPTY = MissingNode.getInstance();

    static final long MAX_DOCUMENT_CHARS = 1_048_576L;

    private static final int MAX_DEPTH = 32;

    private static final JsonMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                .maxDocumentLength(MAX_DOCUMENT_CHARS).maxNestingDepth(MAX_DEPTH).build())
            .build())
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();

    private Json() {
    }

    static JsonMapper mapper() {
        return MAPPER;
    }

    /** The node if it is an object, else {@link #EMPTY}. */
    static JsonNode object(JsonNode node) {
        return node.isObject() ? node : EMPTY;
    }
}
