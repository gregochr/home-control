package org.gregochr.home.sonos.upnp.link;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Consumer;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.PropertySetParser;
import org.gregochr.home.sonos.upnp.XmlRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns an applied NOTIFY into what it is worth (PLAN 5.8): its content is a hint. An AVTransport or
 * RenderingControl {@code LastChange} becomes a player report; a ZoneGroupTopology event is only a trigger for a
 * topology read, never the payload; a ContentDirectory event naming the favourites is a trigger for the favourites
 * cache. An event never marks a player online, never changes the household and never runs a command. A body that
 * fails to parse is logged by size only and schedules a full read.
 */
final class EventProcessor {

    private static final Logger LOG = LoggerFactory.getLogger(EventProcessor.class);
    private static final String FAVOURITES = "FV:2";

    private final LastChangeParser parser;
    private final ListenerHub hub;
    private final AppliedCounters applied;
    private final LastTold told;
    private final Sources sources;
    private final Consumer<LinkKey> fullRead;

    EventProcessor(LastChangeParser parser, ListenerHub hub, AppliedCounters applied, LastTold told,
                   Sources sources, Consumer<LinkKey> fullRead) {
        this.parser = parser;
        this.hub = hub;
        this.applied = applied;
        this.told = told;
        this.sources = sources;
        this.fullRead = fullRead;
    }

    /**
     * The sink for one subscription's lane.
     *
     * @param key the player and service
     * @return a sink that processes its events and turns a gap into a full read
     */
    Lane.Sink sinkFor(LinkKey key) {
        return new Lane.Sink() {
            @Override
            public long losses() {
                return sources.losses(key);
            }

            @Override
            public void apply(Lane.Event event) {
                handle(key, event);
            }

            @Override
            public void gap() {
                lost(key);
            }
        };
    }

    void handle(LinkKey key, Lane.Event event) {
        Map<String, String> variables;
        try {
            variables = PropertySetParser.parse(event.body());
        } catch (XmlRejectedException e) {
            LOG.warn("A NOTIFY body was rejected key={} size={}", key, event.body().length());
            lost(key);
            return;
        }
        switch (key.service()) {
            case AV_TRANSPORT, RENDERING_CONTROL -> lastChange(key, variables.get("LastChange"), event);
            case ZONE_GROUP_TOPOLOGY -> fullRead.accept(key);
            case CONTENT_DIRECTORY -> {
                if (variables.containsKey("FavoritesUpdateID")
                    || namesFavourites(variables.get("ContainerUpdateIDs"))) {
                    hub.favouritesChanged();
                }
            }
        }
    }

    private void lastChange(LinkKey key, String lastChange, Lane.Event event) {
        if (lastChange == null) {
            return;
        }
        PlayerReport report;
        try {
            report = parser.parse(lastChange);
        } catch (XmlRejectedException e) {
            LOG.warn("A LastChange was rejected key={} size={}", key, event.body().length());
            lost(key);
            return;
        }
        boolean overwrote;
        synchronized (applied.lock(key)) {
            applied.bump(key);
            told.update(key.player(), report);
            boolean heard = stoodBy(key);
            // The first event of a subscription says everything, so it makes up for a loss, unless there has been
            // one since it arrived, or it may not be stood by (restore); any later one says only what changed.
            if (event.seq() == 0 && sources.restore(key, event.losses(), report)) {
                return;
            }
            // A read may have made up for a loss since this arrived, and these older words go over its newer ones.
            overwrote = sources.losses(key) != event.losses() && !sources.unheard(key);
            if (overwrote) {
                // ahead of the words: a hub that keeps up would else tell them of a source still heard
                sources.lost(key);
            }
            hub.playerReport(key.player(), report, () -> heard && sources.losses(key) == event.losses());
        }
        if (overwrote) {
            fullRead.accept(key);
        }
    }

    /**
     * Whether words of the source applied now may be stood by: not those of a player that is not usable, or of a
     * subscription that is not live. The latter is counted lost here, ahead of the words: a later event says only what
     * changed, so nothing else would say so.
     */
    private boolean stoodBy(LinkKey key) {
        boolean live = sources.live(key);
        if (!live) {
            sources.lostIfHeard(key);
        }
        return live && sources.mayBeHeard(key.player());
    }

    /** Marks the source as lost, then reads it afresh. */
    private void lost(LinkKey key) {
        sources.lost(key);
        fullRead.accept(key);
    }

    private static boolean namesFavourites(String containerUpdateIds) {
        return containerUpdateIds != null && Arrays.asList(containerUpdateIds.split(",")).contains(FAVOURITES);
    }
}
