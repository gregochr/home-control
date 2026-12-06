package org.gregochr.home.platform.web.sse;

import java.util.HashMap;
import java.util.Map;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;

/**
 * Counts event streams per remote address, so one misbehaving client can't use up the 32 subscriber slots
 * (docs/PLAN.md section 3.4). A slot is taken before an emitter is created and released exactly once, when its
 * stream ends.
 */
public final class SubscriberSlots {

    /** How many event streams one remote address may hold open. */
    public static final int PER_ADDRESS = 8;

    private final Map<String, Integer> open = new HashMap<>();

    /**
     * Takes a slot for an address.
     *
     * @param address the remote address
     * @throws CommandRejectedException {@code subscriber-limit} (503) if the address already holds
     *     {@value #PER_ADDRESS} streams
     */
    public synchronized void acquire(String address) {
        int held = open.getOrDefault(address, 0);
        if (held >= PER_ADDRESS) {
            throw new CommandRejectedException(new Problem(ProblemType.SUBSCRIBER_LIMIT, "Too many subscribers",
                "At most " + PER_ADDRESS + " clients per address can follow the event stream at once", Map.of()));
        }
        open.put(address, held + 1);
    }

    /**
     * Gives a slot back.
     *
     * @param address the remote address the slot was taken for
     */
    public synchronized void release(String address) {
        int held = open.getOrDefault(address, 0);
        if (held <= 1) {
            open.remove(address);
        } else {
            open.put(address, held - 1);
        }
    }

    /**
     * Counts the streams an address holds.
     *
     * @param address the remote address
     * @return the number of open streams
     */
    public synchronized int held(String address) {
        return open.getOrDefault(address, 0);
    }
}
