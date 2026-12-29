package org.gregochr.home.sonos.model;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.Verdict;

/** A relay station's sockets: it tells the truth of who connected, and when, and since when it has been silent. */
final class ModelStation implements RelayStation {

    private final LongSupplier ticker;
    private final Map<InetAddress, Long> connections = new ConcurrentHashMap<>();
    private final Map<InetAddress, Boolean> now = new ConcurrentHashMap<>();
    private final List<Ending> endings = new CopyOnWriteArrayList<>();
    private final Set<InetAddress> taking = ConcurrentHashMap.newKeySet();
    private long silentSince = Long.MIN_VALUE;

    ModelStation(LongSupplier ticker) {
        this.ticker = ticker;
    }

    void connect(InetAddress from) {
        connections.put(from, ticker.getAsLong());
        now.put(from, true);
        taking.add(from);
    }

    /** A listener that connects and takes no audio. */
    void connectTakingNothing(InetAddress from) {
        connect(from);
        taking.remove(from);
    }

    void drop(InetAddress from, EndReason reason) {
        if (now.remove(from) != null) {
            endings.add(new Ending(from, reason, ticker.getAsLong()));
        }
    }

    void silent(boolean is) {
        silentSince = is ? ticker.getAsLong() : Long.MIN_VALUE;
    }

    boolean silentNow() {
        return silentSince != Long.MIN_VALUE;
    }

    @Override
    public boolean awaitAudio(Deadline deadline) {
        return !silentNow();
    }

    @Override
    public Verdict awaitVerdict(Deadline deadline) {
        return Verdict.SUITABLE;
    }

    @Override
    public Verdict verdict() {
        return Verdict.SUITABLE;
    }

    @Override
    public Duration silence() {
        return silentNow() ? Duration.ofNanos(ticker.getAsLong() - silentSince) : Duration.ZERO;
    }

    @Override
    public int failedJoins() {
        return 0;
    }

    @Override
    public boolean connectedSince(InetAddress from, long since) {
        Long at = connections.get(from);
        return at != null && at - since >= 0;
    }

    /** A speaker on the station takes its audio, unless the station is silent. */
    @Override
    public boolean tookSince(Predicate<InetAddress> from, long since, boolean connectedSince) {
        return connections.entrySet().stream().filter(entry -> taking.contains(entry.getKey()) && from.test(entry.getKey())).anyMatch(entry -> {
            long connected = entry.getValue();
            long until = now.containsKey(entry.getKey()) ? ticker.getAsLong() : ended(entry.getKey());
            long first = connected - since >= 0 ? connected : since;
            return (!connectedSince || connected - since >= 0) && until - first >= 0
                && (!silentNow() || silentSince - first > 0);
        });
    }

    private long ended(InetAddress from) {
        return endings.stream().filter(each -> each.from().equals(from)).mapToLong(Ending::tick)
            .reduce(Long.MIN_VALUE / 2, (earlier, later) -> later);
    }

    @Override
    public List<Ending> endings() {
        return List.copyOf(endings);
    }

    @Override
    public boolean listening() {
        return !now.isEmpty();
    }

    @Override
    public Set<InetAddress> listeningFrom() {
        return Set.copyOf(now.keySet());
    }

    @Override
    public boolean refused() {
        return false;
    }
}
