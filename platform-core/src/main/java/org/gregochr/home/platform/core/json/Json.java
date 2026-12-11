package org.gregochr.home.platform.core.json;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes the tolerant reader's Jackson 3 mapper: it refuses a document longer or deeper than the limits it is given,
 * and ignores unknown properties everywhere, so a service may add a field without breaking a client.
 */
public final class Json {

    private Json() {
    }

    /**
     * Makes a mapper with read limits.
     *
     * @param maxDocumentChars the most characters one document may have
     * @param maxDepth the deepest nesting of objects and arrays one document may have
     * @return a new mapper
     * @throws IllegalArgumentException if either limit is not positive
     */
    public static JsonMapper mapper(long maxDocumentChars, int maxDepth) {
        if (maxDocumentChars <= 0 || maxDepth <= 0) {
            throw new IllegalArgumentException("The read limits must be positive: " + maxDocumentChars + " characters, "
                + maxDepth + " deep");
        }
        return JsonMapper.builder(JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                    .maxDocumentLength(maxDocumentChars).maxNestingDepth(maxDepth).build())
                .build())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    }
}
