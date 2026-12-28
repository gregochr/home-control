package org.gregochr.home.platform.client.follow;

/**
 * How much of an event the follower reads.
 *
 * @param maxDepth the deepest nesting an event may have; not used when only the header is read
 * @param headerOnly whether only the envelope's header is judged: {@code data} is cut out as it was written, less the
 *     white space between its tokens, with no limit on its names or its numbers and no tree built of it, so that a
 *     handler can judge each part by itself. Its size is still bounded by {@link StreamSettings#maxEventBytes()}, the
 *     envelope's nesting by {@value org.gregochr.home.platform.core.json.Json#UNJUDGED_MAX_DEPTH} levels, and it must
 *     still be JSON
 */
public record EventReading(int maxDepth, boolean headerOnly) {

    /** The whole event is read, to a depth of 32 (STEP-5, "Parsing and decoding"). */
    public static final EventReading CHECKED = new EventReading(32, false);

    /**
     * Only the header is judged: a snapshot without {@code data.resources} is passed on, so the handler must check
     * for it. The envelope may be {@value org.gregochr.home.platform.core.json.Json#UNJUDGED_MAX_DEPTH} levels deep,
     * itself included.
     */
    public static final EventReading HEADER_ONLY = new EventReading(Integer.MAX_VALUE, true);

    /** Refuses a depth that is not positive. */
    public EventReading {
        if (maxDepth <= 0) {
            throw new IllegalArgumentException("maxDepth must be positive: " + maxDepth);
        }
    }
}
