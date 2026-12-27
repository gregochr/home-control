package org.gregochr.home.admin.settings;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.platform.core.http.BaseUrl;

/**
 * What the owner configured for the admin app (PLAN 4, STEP-8 8a "Configuration"), checked: the two service URLs, the
 * optional deck adapter's and music service's, and how often the pages refresh. Every rule lives in {@link #parse},
 * which names the property that breaks it and never the value of a URL, since a URL in a message can carry a secret.
 *
 * @param sonosUrl sonos-service's base URL
 * @param hueUrl hue-service's base URL
 * @param deckUrl deck-adapter's base URL (health only), or null when the owner left it blank to hide the deck card
 * @param musicUrl music-service's base URL, or null when the owner left it blank
 * @param refresh how often the Devices and Commands pages reload themselves, zero for never
 */
public record AdminSettings(URI sonosUrl, URI hueUrl, URI deckUrl, URI musicUrl, Duration refresh) {

    /** The {@code X-Client-Id} the app labels every read with. It is fixed, not configuration. */
    public static final String CLIENT_ID = "admin";

    /** The shortest refresh the pages accept. */
    public static final Duration REFRESH_MIN = Duration.ofSeconds(5);

    /** The longest refresh the pages accept. */
    public static final Duration REFRESH_MAX = Duration.ofSeconds(60);

    private static final String LOCALHOST = "localhost";

    /**
     * The values as bound, before any rule is applied.
     *
     * @param sonosUrl {@code admin.sonos-url}
     * @param hueUrl {@code admin.hue-url}
     * @param deckUrl {@code admin.deck-url}
     * @param musicUrl {@code admin.music-url}
     * @param refresh {@code admin.refresh}
     */
    public record Raw(String sonosUrl, String hueUrl, String deckUrl, String musicUrl, Duration refresh) {
    }

    /**
     * Checks every rule and builds the settings.
     *
     * @param raw the bound values
     * @return the settings
     * @throws IllegalArgumentException naming the property that breaks a rule
     */
    public static AdminSettings parse(Raw raw) {
        URI sonos = serviceUrl("admin.sonos-url", raw.sonosUrl());
        URI hue = serviceUrl("admin.hue-url", raw.hueUrl());
        URI deck = optionalUrl("admin.deck-url", raw.deckUrl());
        URI music = optionalUrl("admin.music-url", raw.musicUrl());
        checkRefresh(raw.refresh());
        return new AdminSettings(sonos, hue, deck, music, raw.refresh());
    }

    /**
     * Gives the deck adapter's URL, if the owner set one.
     *
     * @return the URL, or empty when the deck card is hidden
     */
    public Optional<URI> deck() {
        return Optional.ofNullable(deckUrl);
    }

    /**
     * Gives the music service's URL, if the owner set one.
     *
     * @return the URL, or empty when the Music page has nothing to read
     */
    public Optional<URI> music() {
        return Optional.ofNullable(musicUrl);
    }

    /**
     * Gives the refresh in whole seconds, as the pages' {@code <meta http-equiv="refresh">} wants it.
     *
     * @return the seconds, zero when the pages do not refresh
     */
    public int refreshSeconds() {
        return (int) refresh.toSeconds();
    }

    private static void checkRefresh(Duration refresh) {
        if (refresh != null && refresh.getNano() != 0) {
            throw new IllegalArgumentException("admin.refresh must be a whole number of seconds");
        }
        boolean off = Duration.ZERO.equals(refresh);
        boolean inRange = refresh != null && refresh.compareTo(REFRESH_MIN) >= 0
            && refresh.compareTo(REFRESH_MAX) <= 0;
        if (!off && !inRange) {
            throw new IllegalArgumentException("admin.refresh must be 0s (off) or between " + REFRESH_MIN + " and "
                + REFRESH_MAX);
        }
    }

    private static URI optionalUrl(String property, String text) {
        return text == null || text.isBlank() ? null : serviceUrl(property, text);
    }

    private static URI serviceUrl(String property, String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(property + " must be set");
        }
        URI uri = BaseUrl.parse(property, text);
        if (!isLiteralOrLocalhost(uri.getHost())) {
            throw new IllegalArgumentException(property + " must name an IP address or localhost: the app talks to "
                + "the services on this machine only");
        }
        return uri;
    }

    private static boolean isLiteralOrLocalhost(String host) {
        if (LOCALHOST.equalsIgnoreCase(host)) {
            return true;
        }
        try {
            InetAddress.ofLiteral(host);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
