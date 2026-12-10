package org.gregochr.home.deck.testing;

import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.deck.companion.CompanionApi;
import org.gregochr.home.deck.companion.PushResult;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;

/**
 * An in-memory {@link CompanionApi}: it records every call, answers from a script (a queue of results, then a
 * per-variable answer, then 200) and can hold a chosen call until the test lets it go, so a test sees a request
 * "in flight" without any timing.
 */
public final class FakeCompanion implements CompanionApi {

    /** One call as the pusher made it. */
    public record Call(String name, String value, Deadline deadline) {
    }

    /** A call held at the fake: the test waits for it to arrive and releases it when it likes. */
    public static final class Gate {
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        /** Blocks until the held call has reached the fake. */
        public void awaitArrived() throws InterruptedException {
            if (!arrived.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("The held call never arrived");
            }
        }

        /** Lets the held call go on. */
        public void release() {
            released.countDown();
        }
    }

    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final AtomicInteger count = new AtomicInteger();
    private final Queue<PushResult> script = new ConcurrentLinkedQueue<>();
    private final Map<String, PushResult> byName = new ConcurrentHashMap<>();
    private final Map<Integer, Gate> gates = new ConcurrentHashMap<>();
    private volatile PushResult fallback = new PushResult.Ok(200);

    /** Answers the next calls with these results, in order, before anything else. */
    public void answerNext(PushResult... results) {
        script.addAll(List.of(results));
    }

    /** Answers every call about this variable with this result (until changed), unless the script has one. */
    public void answerFor(String name, PushResult result) {
        byName.put(name, result);
    }

    /** Stops answering for a variable specially. */
    public void answerNormally(String name) {
        byName.remove(name);
    }

    /** Answers every call the script and the per-variable answers do not cover. */
    public void answerOtherwise(PushResult result) {
        fallback = result;
    }

    /** Holds the nth call (from 1) when it arrives. */
    public Gate hold(int n) {
        Gate gate = new Gate();
        gates.put(n, gate);
        return gate;
    }

    @Override
    public PushResult set(String name, String value, Deadline deadline) {
        int index = count.incrementAndGet();
        calls.add(new Call(name, value, deadline));
        Gate gate = gates.get(index);
        if (gate != null) {
            gate.arrived.countDown();
            try {
                if (!gate.released.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)) {
                    throw new AssertionError("A held call was never released");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new PushResult.Interrupted();
            }
        }
        PushResult scripted = script.poll();
        if (scripted != null) {
            return scripted;
        }
        return byName.getOrDefault(name, fallback);
    }

    /** Every call so far, oldest first. */
    public List<Call> calls() {
        return List.copyOf(calls);
    }

    /** The name and value of each call so far, as {@code name=value}. */
    public List<String> pushed() {
        return calls().stream().map(call -> call.name() + "=" + call.value()).toList();
    }

    /** Waits until at least {@code n} calls have arrived. */
    public void awaitCalls(int n) {
        Eventually.await(n + " calls to Companion (saw " + calls.size() + ")", () -> calls.size() >= n);
    }
}
