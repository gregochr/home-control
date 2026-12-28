package org.gregochr.home.platform.client.follow;

/**
 * Where a follower starts from: the last event a caller had taken before. A connection then asks to resume from
 * {@code id}, and a replay with no snapshot is accepted if its epoch is this one.
 *
 * @param epoch the run of the service
 * @param seq the sequence number of the last event taken
 * @param id that event's {@link StreamEvent#id()}, or null to start from a snapshot
 */
public record StreamPosition(String epoch, long seq, String id) {

    /**
     * Checks the position.
     *
     * @throws IllegalArgumentException if the epoch is missing, the sequence number negative or the id not one the
     *             follower hands over
     */
    public StreamPosition {
        if (epoch == null || epoch.isEmpty()) {
            throw new IllegalArgumentException("A position needs an epoch");
        }
        if (seq < 0) {
            throw new IllegalArgumentException("A position's seq must not be negative: " + seq);
        }
        if (id != null && StreamOrder.valid(id) == null) {
            throw new IllegalArgumentException("A position's id is not an event id");
        }
    }
}
