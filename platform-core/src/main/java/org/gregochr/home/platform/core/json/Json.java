package org.gregochr.home.platform.core.json;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes the tolerant reader's Jackson 3 mapper: it refuses a document longer or deeper than the limits it is given,
 * and ignores unknown properties everywhere, so a service may add a field without breaking a client.
 */
public final class Json {

    /**
     * The deepest nesting {@link #unjudging} reads. A parser keeps about 48 bytes for each level it is inside, so
     * with no limit a few megabytes of brackets would take hundreds of megabytes; this many take about five.
     */
    public static final int UNJUDGED_MAX_DEPTH = 100_000;

    private Json() {
    }

    /**
     * Makes a mapper for reading a document whose parts are judged later, by someone else: its size is limited, and its
     * nesting to {@value #UNJUDGED_MAX_DEPTH} levels, but not the length of its names or of its numbers. Names are not
     * gathered into a table, so none is kept after its document and none is refused for how it hashes. Read with a
     * streaming parser and skip what is not wanted; a tree built of such a document is bounded by little but its size.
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
                .disable(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES)
                .streamReadConstraints(StreamReadConstraints.builder()
                    .maxDocumentLength(maxDocumentChars).maxNestingDepth(UNJUDGED_MAX_DEPTH)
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
