package org.gregochr.home.history.store;

/**
 * One stored row.
 *
 * @param id the row's number
 * @param header the event's header; {@code resource} is empty, never null, and {@code eventId} is epoch-seq
 * @param received when the history stored it (UTC text with three decimals)
 * @param origin {@code live}, or {@code snapshot} for a change found by comparison
 * @param notBefore the earliest the change can have happened, or null if not known or not found by comparison
 * @param skipped the {@code seq} numbers passed over since the event before
 * @param thinned the states of a running ramp left out since the stored one before
 * @param data the {@code data} member's text, as given
 */
public record StoredEvent(long id, EventHeader header, String received, String origin, String notBefore,
        long skipped, long thinned, String data) {
}
