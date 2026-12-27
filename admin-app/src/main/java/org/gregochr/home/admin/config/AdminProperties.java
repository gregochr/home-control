package org.gregochr.home.admin.config;

import java.time.Duration;

import org.gregochr.home.admin.settings.AdminSettings;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code admin} section of {@code config.yaml} (docs/PLAN.md section 4). It copies the owner's values; every rule
 * about them lives in {@link AdminSettings#parse}. A release may only add optional keys.
 *
 * @param serverPort the port the app listens on, on {@code 127.0.0.1} only (mapped to {@code server.port})
 * @param sonosUrl sonos-service's base URL
 * @param hueUrl hue-service's base URL
 * @param deckUrl deck-adapter's base URL, blank to hide the deck card
 * @param musicUrl music-service's base URL, blank to turn its page, dot and card off
 * @param refresh how often the Devices and Commands pages reload themselves, 0 for never
 */
@ConfigurationProperties("admin")
public record AdminProperties(@DefaultValue("8784") int serverPort,
        @DefaultValue("http://127.0.0.1:8781") String sonosUrl,
        @DefaultValue("http://127.0.0.1:8782") String hueUrl,
        @DefaultValue("http://127.0.0.1:8783") String deckUrl,
        @DefaultValue("http://127.0.0.1:8785") String musicUrl, @DefaultValue("15s") Duration refresh) {

    /**
     * Checks every rule and builds the settings.
     *
     * @return the settings
     * @throws IllegalArgumentException naming the property that breaks a rule
     */
    public AdminSettings settings() {
        return AdminSettings.parse(new AdminSettings.Raw(sonosUrl, hueUrl, deckUrl, musicUrl, refresh));
    }
}
