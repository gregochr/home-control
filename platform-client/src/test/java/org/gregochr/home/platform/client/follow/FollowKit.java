package org.gregochr.home.platform.client.follow;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;

/** Lets tests of a handler outside this package run the follower's own reader, ordering and connection. */
public final class FollowKit {

    private final StreamOrder order;
    private final EventReader reader;
    private final long generation;

    /** A follower on its first connection, handing events to this handler. */
    public FollowKit(String service, StreamHandler handler) {
        this.order = new StreamOrder(handler, null);
        this.reader = new EventReader(service);
        this.generation = order.begin().generation();
    }

    /** Reads a payload and takes it in order; fails unless the handler was given it. */
    public void take(String payload) {
        StreamEvent read = reader.read(payload, null)
            .orElseThrow(() -> new AssertionError("The follower could not read " + payload));
        StreamEvent event = new StreamEvent(read.type(), read.service(), read.epoch(), read.seq(), read.ts(),
            read.resource(), read.epoch() + "-" + read.seq(), read.data());
        StreamOrder.Delivery delivery = order.apply(generation, event);
        if (delivery.result() != StreamOrder.Result.SNAPSHOT && delivery.result() != StreamOrder.Result.DELIVERED) {
            throw new AssertionError("Not taken: " + delivery.result());
        }
    }

    /** How a connection ended: the name of why, and the {@code Retry-After} it was given. */
    public record Refused(String end, Duration retryAfter) {
    }

    /** Opens one connection of a stream, which the service is expected to refuse, and says how it ended. */
    public static Refused openRefused(FollowedStream stream) throws InterruptedException {
        HttpClient client = HttpClient.newHttpClient();
        try {
            ManualScheduler scheduler = new ManualScheduler();
            StreamEnvironment environment = new StreamEnvironment(scheduler.clock().ticker(), scheduler,
                new ParkingWaiter(scheduler.clock()), new FixedRandom(0.5), new LivenessRegistry());
            StreamOrder order = new StreamOrder(event -> {
                throw new AssertionError("A refused open hands nothing over");
            }, null);
            StreamSession.Parts parts = new StreamSession.Parts(client, stream.eventsUri(),
                LoopBench.settings(Duration.ofMillis(300), 1_048_576L), environment, order,
                new EventReader(stream.service()),
                new Freshness(Duration.ofSeconds(30), scheduler.clock().ticker()), () -> { }, new AtomicInteger(),
                stream, () -> { }, () -> { },
                tick -> { });
            StreamSession.Result result = new StreamSession(parts, order.begin().generation(), null).run();
            return new Refused(result.end().name(), result.retryAfter());
        } finally {
            client.shutdownNow();
        }
    }
}
