package org.gregochr.home.platform.client.follow;

import java.time.Instant;

/**
 * One event of a followed stream: the envelope's header, and its {@code data} as the service wrote it. Events of
 * every type are handed over, types this version has never heard of included.
 *
 * @param type the envelope's {@code type}, such as {@code snapshot}, {@code state} or {@code command}
 * @param service the name of the followed service, as the follower was given it
 * @param epoch the run of the service that wrote the event
 * @param seq the event's place in that run
 * @param ts when the service says it happened, or null if it sent no readable {@code ts}
 * @param resource the resource path, or null for a snapshot and for an event that names none
 * @param id the last {@code id:} seen on the stream, which resumes after this event, or null if there is no usable one
 * @param data the envelope's {@code data} member as compact JSON text, every member and number written as the service
 *             wrote it, or {@code null} as text if the envelope has none
 */
public record StreamEvent(String type, String service, String epoch, long seq, Instant ts, String resource, String id,
        String data) {
}
