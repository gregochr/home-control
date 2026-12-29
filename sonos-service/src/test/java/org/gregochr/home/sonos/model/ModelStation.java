package org.gregochr.home.sonos.model;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.Verdict;

/** A relay station's sockets: it tells the truth of who connected, and when, and since when it has been silent. */
final class ModelStation implements RelayStation {

    private final LongSupplier ticker;
    private final Map<InetAddress, Long> connections = new ConcurrentHashMap<>();
    private final Map<InetAddress, Boolean> now = new ConcurrentHashMap<>();
    private long silentSince = Long.MIN_VALUE;

    ModelStation(LongSupplier ticker) {
        this.ticker = ticker;
    }

    void connect(InetAddress from) {
        connections.put(from, ticker.getAsLong());
        now.put(from, true);
    }

    void drop(InetAddress from) {
        now.remove(from);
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
    public boolean tookSince(Predicate<InetAddress> from, long since) {
        return now.keySet().stream().anyMatch(from) && (!silentNow() || silentSince - since >= 0)
            || connections.entrySet().stream().anyMatch(entry -> from.test(entry.getKey())
                && entry.getValue() - since >= 0 && (!silentNow() || silentSince - entry.getValue() > 0));
    }

    @Override
    public List<Ending> endings() {
        return List.of();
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
