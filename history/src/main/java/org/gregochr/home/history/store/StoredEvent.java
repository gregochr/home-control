package org.gregochr.home.history.store;

/**
 * One stored row.
 *
 * @param id the row's number
 * @param header the event's header; {@code resource} is empty, never null, and {@code eventId} is epoch-seq
 * @param received when the history stored it (UTC text with three decimals)
 * @param origin how the row came: {@code snapshot} or {@code live}
 * @param notBefore the earliest the found changes can have happened, or null if not known or nothing was found
 * @param found a JSON object of the members of {@code reported} found late, each with the value found (null for one
 *     found cleared), or null if none; it is these that {@code notBefore} speaks of. Where the data holds another
 *     value than the one here, the member changed again, live, in this event
 * @param skipped the {@code seq} numbers passed over since the event before
 * @param thinned the states of a running ramp left out since the stored one before
 * @param data the {@code data} member's text, as given
 */
public record StoredEvent(long id, EventHeader header, String received, String origin, String notBefore,
        String found, long skipped, long thinned, String data) {

    /** Without the data, and with the header's own short form. */
    @Override
    public String toString() {
        return "StoredEvent[id=" + id + ", header=" + header + ", origin=" + origin + "]";
    }
}
