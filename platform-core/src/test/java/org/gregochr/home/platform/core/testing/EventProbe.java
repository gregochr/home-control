package org.gregochr.home.platform.core.testing;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.state.SubscriberSink;

/**
 * Takes the event a real {@link StateStore} sends a real subscriber for something a test does: it subscribes, runs the
 * trigger, and waits (at most {@link TestPatience#PATIENCE}) for the first event that satisfies the predicate. It is
 * how a provider test gets the bytes a service really writes for a pact interaction, from the production path, with
 * neither a hand-written payload nor a guess at "the last event".
 *
 * <p>The subscription opens with the store's snapshot, so a predicate for a snapshot needs no trigger at all, and a
 * predicate for a change must name what makes that change's event its own (its type, its resource and a field of its
 * data), because the snapshot, and other changes the trigger causes, arrive on the same stream.
 */
public final class EventProbe {

    private EventProbe() {
    }

    /**
     * Matches the snapshot that opens a stream.
     *
     * @return the predicate
     */
    public static Predicate<Event> snapshot() {
        return event -> event.type() == EventType.SNAPSHOT;
    }

    /**
     * Matches an occurrence of a resource.
     *
     * @param resource the resource path, such as {@code bridge/home}
     * @return the predicate
     */
    public static Predicate<Event> occurrence(String resource) {
        return event -> event.type() == EventType.OCCURRENCE && resource.equals(event.resource());
    }

    /**
     * Matches a state event of a resource whose state satisfies a test, such as "has a desired lighting".
     *
     * @param resource the resource path
     * @param state what the state must satisfy
     * @return the predicate
     */
    public static Predicate<Event> state(String resource, Predicate<ResourceState> state) {
        return event -> event.type() == EventType.STATE && resource.equals(event.resource())
            && event.data() instanceof ResourceState current && state.test(current);
    }

    /**
     * Matches the command event of a final status that a client's command on a resource ended with.
     *
     * @param resource the resource path the command ran on
     * @param status the command's final status
     * @param clientId the {@code X-Client-Id} of the caller
     * @return the predicate
     */
    public static Predicate<Event> command(String resource, CommandEventStatus status, String clientId) {
        return event -> event.type() == EventType.COMMAND && resource.equals(event.resource())
            && event.data() instanceof CommandEventData data && data.status() == status
            && clientId.equals(data.clientId());
    }

    /**
     * Subscribes to the store, runs the trigger and returns the first event the predicate accepts. The subscriber is
     * closed whatever happens.
     *
     * @param store the store the service publishes to
     * @param trigger what makes the event happen, run after the subscription is open
     * @param wanted which event is the one
     * @return the first matching event
     * @throws InterruptedException if the waiting thread is interrupted
     * @throws AssertionError if no event matched within the patience
     */
    public static Event firstMatching(StateStore store, Runnable trigger, Predicate<Event> wanted)
            throws InterruptedException {
        CompletableFuture<Event> found = new CompletableFuture<>();
        Subscriber subscriber = store.subscribe(null, new SubscriberSink() {
            @Override
            public void send(Event event) throws IOException {
                try {
                    if (wanted.test(event)) {
                        found.complete(event);
                    }
                } catch (RuntimeException e) {
                    found.completeExceptionally(e);
                    throw new IOException("the predicate failed", e);
                }
            }

            @Override
            public void sendHeartbeat() {
                // a heartbeat is never the event a test wants
            }

            @Override
            public void close() {
                // nothing to release
            }
        });
        try {
            trigger.run();
            return found.get(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new AssertionError("No event matched within " + TestPatience.PATIENCE, e);
        } catch (ExecutionException e) {
            throw new AssertionError("The predicate threw", e.getCause());
        } finally {
            subscriber.close();
        }
    }
}
