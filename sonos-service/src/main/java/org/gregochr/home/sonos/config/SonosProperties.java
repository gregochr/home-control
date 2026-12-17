package org.gregochr.home.sonos.config;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.room.SonosSettings;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code sonos} section of {@code config.yaml} (docs/PLAN.md section 4). It copies the owner's values; every rule
 * about them lives in {@link SonosSettings#parse}. A release may only add optional keys.
 *
 * @param serverPort the port the service listens on (mapped to {@code server.port})
 * @param eventPort the port the NOTIFY listener binds
 * @param ssdpPort the fixed source port of the M-SEARCH
 * @param advertiseIp the address speakers call back on, or blank to choose it
 * @param seedIps speakers to ask when SSDP and mDNS find nothing
 * @param household a hashed household id to follow, or blank
 * @param volumeStep how much one volume-up or volume-down changes the volume
 * @param maxVolume the volume every room is capped at unless it has its own cap
 * @param maxVolumePerRoom a room key's own cap
 * @param defaultCoordinator the key of the room whose group {@code group} joins by default, or blank
 * @param favouritesRefresh how often the favourites list is read when no event says it changed
 * @param pins keys pinned to hashed ids
 * @param mdns whether speakers are also looked for over mDNS (on unless set to false)
 * @param art what art may be fetched from outside hosts (ADR-0032)
 * @param mdnsGroup the mDNS group the search joins (its default is in {@code application.yaml}); read only when
 *     {@code mdns} is on
 * @param ramps the limits of ramps
 */
@ConfigurationProperties("sonos")
public record SonosProperties(@DefaultValue("8781") int serverPort, @DefaultValue("3400") int eventPort,
        @DefaultValue("1905") int ssdpPort, String advertiseIp, @DefaultValue List<String> seedIps,
        String household, @DefaultValue("3") int volumeStep, @DefaultValue("60") int maxVolume,
        @DefaultValue Map<String, Integer> maxVolumePerRoom, String defaultCoordinator,
        @DefaultValue("10m") Duration favouritesRefresh, @DefaultValue Pins pins,
        @DefaultValue("true") boolean mdns, String mdnsGroup, @DefaultValue Art art,
        @DefaultValue Ramps ramps) {

    /**
     * Ramps.
     *
     * @param maxActive how many rooms may have a ramp installed at once; a further ramp fails with
     *     {@code conflict}, {@code reason: ramp-limit}
     */
    public record Ramps(@DefaultValue("16") int maxActive) {

        /**
         * Checks the limit.
         *
         * @throws IllegalArgumentException if it is not positive
         */
        public Ramps {
            if (maxActive < 1) {
                throw new IllegalArgumentException("sonos.ramps.max-active must be at least 1");
            }
        }
    }


    /**
     * Pins: for each kind, a key mapped to the {@code id} a resource shows in {@code GET /v1/catalogue}.
     *
     * @param rooms room key to id
     * @param favourites favourite key to id
     */
    public record Pins(@DefaultValue Map<String, String> rooms, @DefaultValue Map<String, String> favourites) {
    }

    /**
     * Outside art: {@code sonos.art.outside} and {@code sonos.art.outside-hosts} (ADR-0032).
     *
     * @param outside {@code any} (the default), {@code listed} or {@code off}
     * @param outsideHosts the exact hosts allowed when {@code outside} is {@code listed}
     */
    public record Art(@DefaultValue("any") String outside, @DefaultValue List<String> outsideHosts) {
    }

    /**
     * Checks every rule and builds the settings.
     *
     * @return the settings
     * @throws IllegalArgumentException naming the property that breaks a rule
     */
    public SonosSettings settings() {
        return SonosSettings.parse(new SonosSettings.Raw(serverPort, eventPort, ssdpPort, advertiseIp, seedIps,
            household, volumeStep, maxVolume, maxVolumePerRoom, defaultCoordinator, favouritesRefresh, pins.rooms(),
            pins.favourites(), mdns, mdnsGroup,
            new SonosSettings.Raw.Art(art.outside(), art.outsideHosts())));
    }
}
