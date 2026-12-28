package org.gregochr.home.deck.deck;

import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.http.BaseUrl;

/**
 * What the owner configured for the deck (PLAN 4, STEP-5 5a "Configuration"), checked: the services' base
 * URLs, the buttons' client id, the two periods and which resources the deck shows. Every rule about those values
 * lives
 * in {@link #parse}, which names the property that breaks it and never the value of a URL.
 *
 * @param companionUrl Companion's base URL, an {@code http} URL whose host is exactly {@code 127.0.0.1}
 * @param sonosUrl sonos-service's base URL
 * @param hueUrl hue-service's base URL
 * @param musicUrl music-service's base URL, or null when the deck does not follow it
 * @param clientId the buttons' {@code X-Client-Id}
 * @param resyncPeriod how often every variable is pushed again from the cache
 * @param syncPeriod how often the sync timestamps are pushed
 * @param sonosRooms the Sonos room keys the deck shows
 * @param hueRooms the Hue room keys the deck shows
 * @param hueZones the Hue zone keys the deck shows
 * @param hueScenes the Hue scene keys the deck shows
 * @param musicEntries the keys of the music list's entries the deck shows
 */
public record DeckLayout(URI companionUrl, URI sonosUrl, URI hueUrl, URI musicUrl, String clientId,
        Duration resyncPeriod, Duration syncPeriod, List<String> sonosRooms, List<String> hueRooms,
        List<String> hueZones, List<String> hueScenes, List<String> musicEntries) {

    /** The stream's own client id, which the buttons' must differ from. */
    public static final String STREAM_CLIENT_ID = "deck_adapter";

    /** The most variables a configuration may produce. */
    public static final int MAX_VARIABLES = 256;

    private static final int GLOBAL_VARIABLES = 8;
    private static final int PER_HUE_GROUP = 2;
    private static final int PER_HUE_SCENE = 1;
    private static final int PER_SONOS_ROOM = 8;
    private static final int MUSIC_GLOBAL_VARIABLES = 3;
    private static final int PER_MUSIC_ENTRY = 3;
    private static final String COMPANION_HOST = "127.0.0.1";
    private static final Duration RESYNC_MIN = Duration.ofSeconds(10);
    private static final Duration RESYNC_MAX = Duration.ofMinutes(10);
    private static final Duration SYNC_MIN = Duration.ofSeconds(5);
    private static final Duration SYNC_MAX = Duration.ofSeconds(30);

    /**
     * The values as bound, before any rule is applied.
     *
     * @param companionUrl {@code deck.companion-url}
     * @param sonosUrl {@code deck.sonos-url}
     * @param hueUrl {@code deck.hue-url}
     * @param clientId {@code deck.client-id}
     * @param resyncPeriod {@code deck.resync-period}
     * @param syncPeriod {@code deck.sync-period}
     * @param sonosRooms {@code deck.variables.sonos-rooms}
     * @param hueRooms {@code deck.variables.hue-rooms}
     * @param hueZones {@code deck.variables.hue-zones}
     * @param hueScenes {@code deck.variables.hue-scenes}
     * @param musicUrl {@code deck.music-url}, blank or null for none
     * @param musicEntries {@code deck.variables.music-entries}
     */
    public record Raw(String companionUrl, String sonosUrl, String hueUrl, String clientId, Duration resyncPeriod,
            Duration syncPeriod, List<String> sonosRooms, List<String> hueRooms, List<String> hueZones,
            List<String> hueScenes, String musicUrl, List<String> musicEntries) {
    }

    /**
     * Checks every rule and builds the layout.
     *
     * @param raw the bound values
     * @return the layout
     * @throws IllegalArgumentException naming the property that breaks a rule
     */
    public static DeckLayout parse(Raw raw) {
        URI companion = BaseUrl.parse("deck.companion-url", raw.companionUrl());
        if (!COMPANION_HOST.equals(companion.getHost())) {
            throw new IllegalArgumentException("deck.companion-url must use the host " + COMPANION_HOST
                + ": Companion's API has no authentication and listens on that address only");
        }
        URI sonos = BaseUrl.parse("deck.sonos-url", raw.sonosUrl());
        URI hue = BaseUrl.parse("deck.hue-url", raw.hueUrl());
        checkClientId(raw.clientId());
        checkRange("deck.resync-period", raw.resyncPeriod(), RESYNC_MIN, RESYNC_MAX);
        checkRange("deck.sync-period", raw.syncPeriod(), SYNC_MIN, SYNC_MAX);
        URI music = raw.musicUrl() == null || raw.musicUrl().isBlank() ? null
            : BaseUrl.parse("deck.music-url", raw.musicUrl());
        List<String> entries = keys("deck.variables.music-entries", raw.musicEntries());
        if (music == null && !entries.isEmpty()) {
            throw new IllegalArgumentException("deck.variables.music-entries needs deck.music-url");
        }
        DeckLayout layout = new DeckLayout(companion, sonos, hue, music, raw.clientId(), raw.resyncPeriod(),
            raw.syncPeriod(), keys("deck.variables.sonos-rooms", raw.sonosRooms()),
            keys("deck.variables.hue-rooms", raw.hueRooms()), keys("deck.variables.hue-zones", raw.hueZones()),
            keys("deck.variables.hue-scenes", raw.hueScenes()), entries);
        if (layout.variableCount() > MAX_VARIABLES) {
            throw new IllegalArgumentException("deck.variables would produce " + layout.variableCount()
                + " Companion variables; the most is " + MAX_VARIABLES);
        }
        return layout;
    }

    /**
     * Counts the Companion variables this layout produces.
     *
     * @return the count
     */
    public int variableCount() {
        return GLOBAL_VARIABLES + PER_SONOS_ROOM * sonosRooms.size()
            + PER_HUE_GROUP * (hueRooms.size() + hueZones.size()) + PER_HUE_SCENE * hueScenes.size()
            + (musicUrl == null ? 0 : MUSIC_GLOBAL_VARIABLES + PER_MUSIC_ENTRY * musicEntries.size());
    }

    /**
     * Returns the services the deck follows.
     *
     * @return Hue and Sonos, and the music service when it has a URL
     */
    public List<ServiceName> services() {
        return musicUrl == null ? List.of(ServiceName.HUE, ServiceName.SONOS) : List.of(ServiceName.values());
    }

    /**
     * Returns the URI of a service's event stream.
     *
     * @param service a service the deck follows
     * @return its base URL followed by {@code /v1/events}
     */
    public URI eventsUri(ServiceName service) {
        URI base = switch (service) {
            case HUE -> hueUrl;
            case SONOS -> sonosUrl;
            case MUSIC -> Objects.requireNonNull(musicUrl, "deck.music-url");
        };
        return URI.create(base + "/v1/events");
    }

    /**
     * Lists the resource paths whose presence in a service's snapshot the deck relies on. Hue scenes are not
     * resources, so they are not listed.
     *
     * @param service the service
     * @return paths such as {@code rooms/lounge}
     */
    public List<String> resourcePaths(ServiceName service) {
        return switch (service) {
            case SONOS -> sonosRooms.stream().map(key -> "rooms/" + key).toList();
            case HUE -> Stream.concat(hueRooms.stream().map(key -> "rooms/" + key),
                hueZones.stream().map(key -> "zones/" + key)).toList();
            case MUSIC -> musicEntries.stream().map(key -> "entries/" + key).toList();
        };
    }

    private static void checkClientId(String clientId) {
        if (clientId == null || !ResourceKey.isValid(clientId)) {
            throw new IllegalArgumentException("deck.client-id must be a key: a lowercase letter, then lowercase "
                + "letters, digits and underscores, up to 32 characters (the services label any other id invalid)");
        }
        if (STREAM_CLIENT_ID.equals(clientId)) {
            throw new IllegalArgumentException("deck.client-id must not be " + STREAM_CLIENT_ID
                + ", which the adapter's own streams use");
        }
    }

    private static void checkRange(String property, Duration value, Duration min, Duration max) {
        if (value == null || value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw new IllegalArgumentException(property + " must be between " + min + " and " + max);
        }
    }

    private static List<String> keys(String property, List<String> keys) {
        Set<String> seen = new HashSet<>();
        for (int index = 0; index < keys.size(); index++) {
            String key = keys.get(index);
            if (key == null || !ResourceKey.isValid(key)) {
                throw new IllegalArgumentException(property + "[" + index + "] is not a valid key");
            }
            if (!seen.add(key)) {
                throw new IllegalArgumentException(property + "[" + index + "] appears twice");
            }
        }
        return List.copyOf(keys);
    }
}
