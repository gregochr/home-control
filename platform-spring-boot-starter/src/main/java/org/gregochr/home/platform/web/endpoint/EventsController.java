package org.gregochr.home.platform.web.endpoint;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.web.sse.SseSession;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@code GET /v1/events}: a server-sent event stream that opens with a snapshot (or a replay, when
 * {@code Last-Event-ID} is still inside the ring) and then carries every change.
 *
 * <p>Both subscriber limits, 8 per remote address and 32 in all, are checked before the handler returns an
 * emitter, so a refused subscriber gets 503 {@code subscriber-limit} as problem JSON even when it asked for
 * {@code text/event-stream}.
 */
@RestController
public class EventsController {

    private final StateStore store;
    private final EventCodec codec;
    private final SubscriberSlots slots;
    private final SseSessions sessions;

    /**
     * Creates the controller.
     *
     * @param store the service's state store
     * @param codec writes events as JSON
     * @param slots counts streams per remote address
     * @param sessions tracks open streams for shutdown
     */
    public EventsController(StateStore store, EventCodec codec, SubscriberSlots slots, SseSessions sessions) {
        this.store = store;
        this.codec = codec;
        this.slots = slots;
        this.sessions = sessions;
    }

    /**
     * Opens an event stream.
     *
     * @param lastEventId the client's {@code Last-Event-ID} ({@code <epoch>-<seq>}), if it is resuming
     * @param request the request, for the remote address
     * @return the stream
     * @throws CommandRejectedException {@code shutting-down} (503) once shutdown has begun, or
     *     {@code subscriber-limit} (503)
     */
    @GetMapping(path = "/v1/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@RequestHeader(name = "Last-Event-ID", required = false) String lastEventId,
            HttpServletRequest request) {
        if (sessions.closing()) {
            throw new CommandRejectedException(new Problem(ProblemType.SHUTTING_DOWN, "Shutting down",
                "The service is stopping and takes no new event streams", Map.of()));
        }
        String address = request.getRemoteAddr();
        slots.acquire(address);
        SseSession session = sessions.open(codec, () -> slots.release(address));
        try {
            session.bind(store.subscribe(lastEventId, session));
        } catch (RuntimeException refused) {
            session.abandon();
            throw refused;
        }
        return session.emitter();
    }
}
