package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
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
    private final ReadAgain again;
    private final LongSupplier ticker;
    private final Duration timeout;

    FullReads(LinkedTransport transport, ListenerHub hub, AppliedCounters applied, LastTold told, Sources sources,
              LongSupplier ticker, Duration timeout, ReadAgain again) {
        this.sources = sources;
        this.transport = transport;
        this.hub = hub;
        this.applied = applied;
        this.told = told;
        this.ticker = ticker;
        this.timeout = timeout;
        this.again = again;
    }

    void read(LinkKey key) {
        long mark = applied.get(key);
        boolean certain = sources.live(key);
        long losses = sources.losses(key);
        Deadline deadline = Deadline.after(ticker, timeout);
        PlayerId player = key.player();
        if (key.service() == EventService.ZONE_GROUP_TOPOLOGY) {
            readTopology(key, deadline, certain, losses);
            return;
        }
        if (key.service() == EventService.CONTENT_DIRECTORY) {
            hub.favouritesChanged();
            return;
        }
        Optional<PlayerReport> report = key.service() == EventService.AV_TRANSPORT
            ? transportReport(player, deadline) : renderingReport(player, deadline);
        if (report.isEmpty()) {
            failed(key);
            return;
        }
        again.answered(key);
        synchronized (applied.lock(key)) {
            if (applied.get(key) != mark) {
                LOG.debug("A full read was discarded because a newer event was applied key={}", key);
                if (sources.unheard(key)) {
                    // only a whole read makes up for a loss, and the event that overtook this one is not one
                    again.soon(key);
                }
                return;
            }
            told.update(player, report.get());
            // certain says how the read began; whether it may restore now is looked at as it does (Sources.restore)
            apply(key, losses, certain, report.get());
        }
    }

    /** An event may have asked for it, so if it fails what is held is what it was before. */
    private void readTopology(LinkKey key, Deadline deadline, boolean certain, long losses) {
        if (!transport.addressable(key.player())) {
            // its player has left, so no call would be made and nothing is learnt: the anchor is asked in its place
            if (!sources.askedOfTheAnchor(key) && unread(key)) {
                again.notMade(key);
            }
            return;
        }
        long before = sources.readMark();
        if (!(transport.readTopology(key.player(), deadline, sources.readMark()) instanceof CallResult.Ok<?>)) {
            sources.lost(key);
            failed(key);
            return;
        }
        // looked at once the answer is noted: a player that goes from here on is a loss counted since the read began
        if (certain && sources.live(key) && sources.mayBeHeard()) {
            sources.topologyRead(key, losses, before);
        }
    }

    private void failed(LinkKey key) {
        if (unread(key)) {
            again.failed(key);
        }
    }

    /** A source that is lost though its subscription is live has only a read to restore it. */
    private boolean unread(LinkKey key) {
        return sources.unheard(key) && sources.live(key);
    }

    /** A read restores only if the source was certain all the way through: else it gives values and no more. */
    private void apply(LinkKey key, long losses, boolean certain, PlayerReport report) {
        if (!certain) {
            sources.lostIfHeard(key);
        } else if (sources.restore(key, losses, report)) {
            return;
        }
        hub.playerReport(key.player(), report);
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
