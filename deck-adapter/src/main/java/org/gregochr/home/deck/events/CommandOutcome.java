package org.gregochr.home.deck.events;

import java.time.Instant;

/**
 * What a {@code command} event says. Every text is cleaned and bounded by the decoder; any field the service left
 * out is null.
 *
 * @param resource the resource path the command ran on, such as {@code rooms/lounge}
 * @param command the command's name
 * @param status the final status, such as {@code succeeded}, {@code failed} or {@code dropped_stale}
 * @param problemType the problem's {@code type} URI, when the command failed
 * @param clientId the caller's {@code X-Client-Id}
 * @param finishedAt when the command ended
 */
public record CommandOutcome(String resource, String command, String status, String problemType, String clientId,
        Instant finishedAt) {
}
