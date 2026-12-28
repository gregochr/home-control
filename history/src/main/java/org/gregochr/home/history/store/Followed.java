package org.gregochr.home.history.store;

/**
 * How far one service's stream has been stored.
 *
 * @param service the service
 * @param epoch the run of the service
 * @param seq the last event stored or thinned
 * @param lastHeard when the stream was last heard, as last saved (UTC text with three decimals)
 * @param connected whether the stream was connected when last saved
 */
public record Followed(String service, String epoch, long seq, String lastHeard, boolean connected) {

    /**
     * The id to resume the stream from, as {@code Last-Event-ID}.
     *
     * @return the id
     */
    public String lastEventId() {
        return epoch + "-" + seq;
    }
}
