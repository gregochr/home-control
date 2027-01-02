package org.gregochr.home.platform.client.follow;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * One pass over an envelope: the header's members, and where in the payload its {@code data} stands, so that it can be
 * taken from the payload itself with no number rounded or rewritten. Of two members of one name the last wins. A member
 * of the wrong kind reads as if it were not there ({@code seq} as -1).
 */
record EnvelopeScan(String type, String epoch, long seq, String ts, String resource, int from, int to) {

    /**
     * Reads a payload.
     *
     * @return what was found, or null if the payload is not one JSON object and nothing else
     * @throws tools.jackson.core.JacksonException if it is not JSON or is over the mapper's limits
     */
    static EnvelopeScan of(JsonMapper mapper, String payload) {
        try (JsonParser parser = mapper.createParser(payload)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return null;
            }
            Members members = new Members();
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                members.take(parser.currentName(), parser);
            }
            return parser.currentToken() == JsonToken.END_OBJECT && parser.nextToken() == null ? members.scan() : null;
        }
    }

    /** Whether this is an envelope's header: a type, an epoch, a whole seq, and the resource a state is of. */
    boolean isHeader() {
        return type != null && epoch != null && !epoch.isEmpty() && seq >= 0
            && (!"state".equals(type) || resource != null);
    }

    private static final class Members {

        private String type;
        private String epoch;
        private long seq = -1;
        private String ts;
        private String resource;
        private int from = -1;
        private int to = -1;

        /** Reads the value that follows a name, keeping what the header needs of it. */
        private void take(String name, JsonParser parser) {
            JsonToken value = parser.nextToken();
            int start = Math.toIntExact(parser.currentTokenLocation().getCharOffset());
            String text = value == JsonToken.VALUE_STRING ? parser.getString() : null;
            switch (name) {
                case "type" -> type = text;
                case "epoch" -> epoch = text;
                case "ts" -> ts = text;
                case "resource" -> resource = text;
                case "seq" -> seq = whole(value, parser);
                default -> {
                }
            }
            // A string has been read through by getString above, and every other scalar by nextToken.
            if (value.isStructStart()) {
                parser.skipChildren();
            }
            if ("data".equals(name)) {
                from = start;
                to = Math.toIntExact(parser.currentLocation().getCharOffset());
            }
        }

        private static long whole(JsonToken value, JsonParser parser) {
            boolean fits = value == JsonToken.VALUE_NUMBER_INT
                && parser.getNumberType() != JsonParser.NumberType.BIG_INTEGER;
            return fits ? parser.getLongValue() : -1;
        }

        private EnvelopeScan scan() {
            return new EnvelopeScan(type, epoch, seq, ts, resource, from, to);
        }
    }
}
