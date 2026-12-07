package org.gregochr.home.sonos.room;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;

/**
 * Reads each player's model name once, from its device description, so the catalogue can show it. A read that fails
 * is tried again when the next topology arrives.
 */
public final class ModelReader implements DeviceListener {

    /** Reads one player's model. */
    @FunctionalInterface
    public interface Source {

        /**
         * Reads the model.
         *
         * @param player the player
         * @param deadline when the call must be over
         * @return the model name
         */
        CallResult<String> read(PlayerId player, Instant deadline);
    }

    private final Executor executor;
    private final Source source;
    private final Clock clock;
    private final Duration timeout;
    private final BiConsumer<PlayerId, String> sink;
    private final Set<PlayerId> asked = ConcurrentHashMap.newKeySet();

    /**
     * Creates the reader.
     *
     * @param executor runs the reads, off the caller's thread
     * @param source reads a model from a speaker
     * @param clock the clock the deadlines are read from
     * @param timeout how long one read may take
     * @param sink takes each model that was read
     */
    public ModelReader(Executor executor, Source source, Clock clock, Duration timeout,
                       BiConsumer<PlayerId, String> sink) {
        this.executor = executor;
        this.source = source;
        this.clock = clock;
        this.timeout = timeout;
        this.sink = sink;
    }

    @Override
    public void topologyChanged(Topology topology) {
        for (Player player : topology.players()) {
            if (asked.add(player.id())) {
                executor.execute(() -> read(player.id()));
            }
        }
    }

    private void read(PlayerId player) {
        if (source.read(player, clock.instant().plus(timeout)) instanceof CallResult.Ok<String> ok
            && ok.value() != null) {
            sink.accept(player, ok.value());
        } else {
            asked.remove(player);
        }
    }

    @Override
    public void playerReport(PlayerId player, PlayerReport report) {
        // Not about models.
    }

    @Override
    public void favouritesChanged() {
        // Not about models.
    }

    @Override
    public void statusChanged(PlayerId player) {
        // Not about models.
    }

    @Override
    public void householdChanged() {
        // Not about models.
    }
}
