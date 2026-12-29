package org.gregochr.home.sonos.relay;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** What a station remembers of its joins and listeners. Not thread safe: the station's lock guards it. */
final class History {

    /** The window failed joins are counted over. */
    static final Duration JOIN_WINDOW = Duration.ofMinutes(10);
    static final int ENDINGS_KEPT = 32;

    private final Deque<Long> failedJoins = new ArrayDeque<>();
    private final Deque<Ending> endings = new ArrayDeque<>();
    private final Map<InetAddress, Long> connected = new HashMap<>();
    /** When audio last went out to each address. */
    private final Map<InetAddress, Long> took = new HashMap<>();

    void joinFailed(long now) {
        forgetOldJoins(now);
        failedJoins.addLast(now);
    }

    int failedJoins(long now) {
        forgetOldJoins(now);
        return failedJoins.size();
    }

    void connected(InetAddress from, long now) {
        connected.put(from, now);
    }

    boolean connectedSince(InetAddress from, long since) {
        Long at = connected.get(from);
        return at != null && at - since >= 0;
    }

    void took(InetAddress from, long now) {
        took.put(from, now);
    }

    Set<InetAddress> tookSince(long since, boolean connectedSince) {
        return took.entrySet().stream()
            .filter(entry -> entry.getValue() - since >= 0
                && (!connectedSince || connectedSince(entry.getKey(), since)))
            .map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    void ended(Ending ending) {
        endings.addLast(ending);
        if (endings.size() > ENDINGS_KEPT) {
            endings.pollFirst();
        }
    }

    List<Ending> endings() {
        return List.copyOf(endings);
    }

    private void forgetOldJoins(long now) {
        while (!failedJoins.isEmpty() && now - failedJoins.peekFirst() >= JOIN_WINDOW.toNanos()) {
            failedJoins.pollFirst();
        }
    }
}
