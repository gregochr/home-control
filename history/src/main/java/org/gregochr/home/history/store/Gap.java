package org.gregochr.home.history.store;

/**
 * A time the history was not listening to a service.
 *
 * @param service the service
 * @param from when the stream was last heard (UTC text with three decimals)
 * @param to the time of the snapshot that ended the gap, or null if it is not known because the service's clock moved
 *     back
 * @param reason why: {@code first}, {@code service-restarted}, {@code too-far-behind}, {@code unreadable-event},
 *     {@code fault}, {@code disk}, {@code cannot-write} or {@code clock-moved-back}
 * @param resumed the time of that snapshot, never null: where the record goes on. In a {@code clock-moved-back} gap it
 *     and {@code from} come from different readings of the clock, and need not be in order
 */
public record Gap(String service, String from, String to, String reason, String resumed) {
}
