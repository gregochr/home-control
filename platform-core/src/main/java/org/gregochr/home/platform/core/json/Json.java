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
     * Makes a mapper for reading a document whose parts are judged later, by someone else: only its size is limited,
     * not its nesting, the length of its names or the length of its numbers. Read with a streaming parser and skip
     * what is not wanted; a tree built of such a document is bounded by nothing but its size.
     *
     * @param maxDocumentChars the most characters one document may have
     * @return a new mapper
     * @throws IllegalArgumentException if the limit is not positive
     */
    public static JsonMapper unjudging(long maxDocumentChars) {
        if (maxDocumentChars <= 0) {
            throw new IllegalArgumentException("The read limit must be positive: " + maxDocumentChars);
        }
        return JsonMapper.builder(JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                    .maxDocumentLength(maxDocumentChars).maxNestingDepth(Integer.MAX_VALUE)
                    .maxNameLength(Integer.MAX_VALUE).maxNumberLength(Integer.MAX_VALUE)
                    .maxStringLength(Integer.MAX_VALUE).build())
                .build())
            .build();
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
