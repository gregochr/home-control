package org.gregochr.home.deck.config;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.deck.deck.DeckLayout;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code deck} section of {@code config.yaml} (docs/PLAN.md section 4). It copies the owner's values; every rule
 * about them lives in {@link DeckLayout#parse}. A release may only add optional keys.
 *
 * @param serverPort the port the adapter listens on, on {@code 127.0.0.1} only (mapped to {@code server.port})
 * @param clientId the buttons' {@code X-Client-Id}
 * @param companionUrl Companion's base URL
 * @param sonosUrl sonos-service's base URL
 * @param hueUrl hue-service's base URL
 * @param musicUrl music-service's base URL; blank, the default, means the deck does not follow it
 * @param resyncPeriod how often every variable is pushed again from the cache
 * @param syncPeriod how often the sync timestamps are pushed
 * @param variables which resources the deck shows
 */
@ConfigurationProperties("deck")
public record DeckProperties(@DefaultValue("8783") int serverPort, @DefaultValue("deck") String clientId,
        @DefaultValue("http://127.0.0.1:8000") String companionUrl,
        @DefaultValue("http://127.0.0.1:8781") String sonosUrl,
        @DefaultValue("http://127.0.0.1:8782") String hueUrl, @DefaultValue("") String musicUrl,
        @DefaultValue("60s") Duration resyncPeriod,
        @DefaultValue("15s") Duration syncPeriod, @DefaultValue Variables variables) {

    /**
     * The resources the deck shows.
     *
     * @param sonosRooms Sonos room keys
     * @param hueRooms Hue room keys
     * @param hueZones Hue zone keys
     * @param hueScenes Hue scene keys, {@code <group key>_<scene key>}
     * @param musicEntries keys of the music list's entries
     */
    public record Variables(@DefaultValue List<String> sonosRooms, @DefaultValue List<String> hueRooms,
            @DefaultValue List<String> hueZones, @DefaultValue List<String> hueScenes,
            @DefaultValue List<String> musicEntries) {
    }

    /**
     * Checks every rule and builds the layout.
     *
     * @return the layout
     * @throws IllegalArgumentException naming the property that breaks a rule
     */
    public DeckLayout layout() {
        return DeckLayout.parse(new DeckLayout.Raw(companionUrl, sonosUrl, hueUrl, clientId, resyncPeriod,
            syncPeriod, variables.sonosRooms(), variables.hueRooms(), variables.hueZones(), variables.hueScenes(),
            musicUrl, variables.musicEntries()));
    }
}
