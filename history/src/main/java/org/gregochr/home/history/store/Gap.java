package org.gregochr.home.history.store;

/**
 * A time the history was not listening to a service.
 *
 * @param service the service
 * @param from when the stream was last heard (UTC text with three decimals)
 * @param to the time of the snapshot that ended the gap
 * @param reason why: {@code first}, {@code service-restarted}, {@code too-far-behind}, {@code unreadable-event},
 *     {@code fault}, {@code disk} or {@code cannot-write}
 */
public record Gap(String service, String from, String to, String reason) {
}
