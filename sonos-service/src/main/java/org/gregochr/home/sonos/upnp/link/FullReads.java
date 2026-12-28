package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A full read of one service on one player (PLAN 5.7): AVTransport is {@code GetTransportInfo},
 * {@code GetMediaInfo} and {@code GetPositionInfo}; RenderingControl is {@code GetVolume}, {@code GetMute} and
 * {@code GetOutputFixed}; ZoneGroupTopology is a topology read, published through the cache; ContentDirectory
 * tells the listeners the favourites may have changed. A read never overwrites a newer event: it captures the
 * applied-event counter when it starts and discards its result if the counter has moved. A read with a failed call
 * reports nothing (the failure already fed the player's health).
 */
final class FullReads {

    private static final Logger LOG = LoggerFactory.getLogger(FullReads.class);

    private final LinkedTransport transport;
    private final ListenerHub hub;
    private final AppliedCounters applied;
    private final LastTold told;
    private final Sources sources;
    private final LongSupplier ticker;
    private final Duration timeout;

    FullReads(LinkedTransport transport, ListenerHub hub, AppliedCounters applied, LastTold told, Sources sources,
              LongSupplier ticker, Duration timeout) {
        this.sources = sources;
        this.transport = transport;
        this.hub = hub;
        this.applied = applied;
        this.told = told;
        this.ticker = ticker;
        this.timeout = timeout;
    }

    void read(LinkKey key) {
        long mark = applied.get(key);
        long losses = sources.losses(key);
        Deadline deadline = Deadline.after(ticker, timeout);
        PlayerId player = key.player();
        Optional<PlayerReport> report = switch (key.service()) {
            case AV_TRANSPORT -> transportReport(player, deadline);
            case RENDERING_CONTROL -> renderingReport(player, deadline);
            case ZONE_GROUP_TOPOLOGY -> {
                transport.readTopology(player, deadline);
                yield Optional.empty();
            }
            case CONTENT_DIRECTORY -> {
                hub.favouritesChanged();
                yield Optional.empty();
            }
        };
        if (report.isEmpty()) {
            return;
        }
        synchronized (applied.lock(key)) {
            if (applied.get(key) != mark) {
                LOG.debug("A full read was discarded because a newer event was applied key={}", key);
                return;
            }
            told.update(player, report.get());
            // one begun before a loss still says what it saw, but restores nothing
            if (!sources.unlessLost(key, losses, () -> hub.playerRead(player, key.service(), report.get()))) {
                hub.playerReport(player, report.get());
            }
        }
    }

    private Optional<PlayerReport> transportReport(PlayerId player, Deadline deadline) {
        Optional<TransportState> state = value(transport.transportInfo(player, deadline));
        Optional<PlayerReport> media = value(transport.mediaInfo(player, deadline));
        Optional<PlayerReport> position = value(transport.positionInfo(player, deadline));
        if (state.isEmpty() || media.isEmpty() || position.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new PlayerReport(state.get(), media.get().avTransportUri(), media.get().source(),
            media.get().avTransportMetadata(), null, position.get().currentTrackUri(), position.get().track(),
            null, null, null, media.get().avTransportArt(), null));
    }

    private Optional<PlayerReport> renderingReport(PlayerId player, Deadline deadline) {
        Optional<Integer> volume = value(transport.volume(player, deadline));
        Optional<Boolean> muted = value(transport.mute(player, deadline));
        Optional<Boolean> fixed = value(transport.outputFixed(player, deadline));
        if (volume.isEmpty() || muted.isEmpty() || fixed.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, volume.get(),
            muted.get(), fixed.get()));
    }

    private static <T> Optional<T> value(CallResult<T> result) {
        return result instanceof CallResult.Ok<T> ok ? Optional.ofNullable(ok.value()) : Optional.empty();
    }
}
