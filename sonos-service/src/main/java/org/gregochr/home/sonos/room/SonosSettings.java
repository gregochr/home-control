package org.gregochr.home.sonos.room;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.naming.DeviceIds;
import org.gregochr.home.platform.core.naming.PinChecks;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideMode;

/**
 * The validated {@code sonos.*} configuration (docs/PLAN.md section 4). Every rule that stops start-up is here, so
 * the Spring binding in {@code config} stays a plain copy of the owner's values.
 *
 * @param serverPort the REST port
 * @param eventPort the port the NOTIFY listener binds
 * @param ssdpPort the fixed source port of the M-SEARCH
 * @param advertiseIp the address speakers call back on, when the owner sets it
 * @param seedIps speakers to ask for the topology when SSDP finds nothing
 * @param household a hashed household id to follow, or blank to follow the only one found
 * @param volumeStep how much one volume-up or volume-down changes the volume
 * @param maxVolume the volume every room is capped at unless it has a cap of its own
 * @param maxVolumePerRoom a room key's own cap, which replaces {@code maxVolume} for that room
 * @param defaultCoordinator the key of the room whose group {@code group} joins by default, or null
 * @param favouritesRefresh how often the favourites list is read when no event says it changed
 * @param pins pinned room and favourite keys
 * @param mdns whether speakers are also looked for over mDNS
 * @param mdnsGroup the link-local multicast group the mDNS search joins, or null when mDNS is off
 * @param relayEnabled whether radio is relayed (ADR-0037)
 * @param relayPort the port speakers play from
 * @param artRules whether and from which hosts outside art may be fetched (ADR-0032)
 */
public record SonosSettings(int serverPort, int eventPort, int ssdpPort, Optional<InetAddress> advertiseIp,
                            List<InetAddress> seedIps, String household, int volumeStep, int maxVolume,
                            Map<String, Integer> maxVolumePerRoom, ResourceKey defaultCoordinator,
                            Duration favouritesRefresh, Pins pins, boolean mdns,
                            InetAddress mdnsGroup, ArtRules artRules, boolean relayEnabled, int relayPort) {

    /** The most any volume can be. */
    public static final int VOLUME_MAX = 100;
    private static final int MAX_PORT = 65535;
    private static final int MAX_STEP = 20;
    private static final Duration MIN_REFRESH = Duration.ofMinutes(1);
    private static final Duration MAX_REFRESH = Duration.ofDays(1);
    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}");

    /**
     * The owner's values as bound, before any rule is checked.
     *
     * @param serverPort the REST port
     * @param eventPort the NOTIFY listener's port
     * @param ssdpPort the M-SEARCH source port
     * @param advertiseIp blank or an IPv4 literal
     * @param seedIps IPv4 literals
     * @param household blank or a 16-hex hashed id
     * @param volumeStep a step from 1 to 20
     * @param maxVolume a volume from 0 to 100
     * @param maxVolumePerRoom room key to cap
     * @param defaultCoordinator blank or a room key
     * @param favouritesRefresh a duration from a minute to a day
     * @param roomPins room key to hashed id
     * @param favouritePins favourite key to hashed id
     * @param mdns whether to look for speakers over mDNS too
     * @param mdnsGroup an IPv4 link-local multicast literal; read only when {@code mdns} is on
     * @param art the outside art setting
     */
    public record Raw(int serverPort, int eventPort, int ssdpPort, String advertiseIp, List<String> seedIps,
                      String household, int volumeStep, int maxVolume, Map<String, Integer> maxVolumePerRoom,
                      String defaultCoordinator, Duration favouritesRefresh, Map<String, String> roomPins,
                      Map<String, String> favouritePins, boolean mdns, String mdnsGroup, Art art,
                      Relay relay) {

        /**
         * The outside art values as bound.
         *
         * @param outside {@code any}, {@code listed} or {@code off}; blank means {@code any}
         * @param outsideHosts host names, each checked by the host rules; used only for {@code listed}
         */
        public record Art(String outside, List<String> outsideHosts) {
        }

        /**
         * The radio relay as written ({@code sonos.relay.*}).
         *
         * @param enabled whether radio is relayed
         * @param port the port speakers play from
         */
        public record Relay(boolean enabled, int port) {

            /** The values when the section is absent. */
            public static final Relay DEFAULT = new Relay(true, 8791);
        }

        /**
         * Settings with the relay as it is by default.
         */
        public Raw(int serverPort, int eventPort, int ssdpPort, String advertiseIp, List<String> seedIps,
                   String household, int volumeStep, int maxVolume, Map<String, Integer> maxVolumePerRoom,
                   String defaultCoordinator, Duration favouritesRefresh, Map<String, String> roomPins,
                   Map<String, String> favouritePins, boolean mdns, String mdnsGroup, Art art) {
            this(serverPort, eventPort, ssdpPort, advertiseIp, seedIps, household, volumeStep, maxVolume,
                maxVolumePerRoom, defaultCoordinator, favouritesRefresh, roomPins, favouritePins, mdns, mdnsGroup,
                art, Relay.DEFAULT);
        }
    }

    /**
     * Checks every rule and builds the settings.
     *
     * @param raw the bound values
     * @return the settings
     * @throws IllegalArgumentException naming the property that breaks a rule
     */
    public static SonosSettings parse(Raw raw) {
        int relayPort = relayPort(raw);
        return new SonosSettings(port("server-port", raw.serverPort()), port("event-port", raw.eventPort()),
            port("ssdp-port", raw.ssdpPort()), advertise(raw.advertiseIp()), seeds(raw.seedIps()),
            household(raw.household()), range("volume-step", raw.volumeStep(), 1, MAX_STEP),
            range("max-volume", raw.maxVolume(), 0, VOLUME_MAX), caps(raw.maxVolumePerRoom()),
            coordinator(raw.defaultCoordinator()), refresh(raw.favouritesRefresh()),
            new Pins(PinChecks.check("sonos.pins.rooms", entries(raw.roomPins())),
                PinChecks.check("sonos.pins.favourites", entries(raw.favouritePins()))), raw.mdns(),
            mdnsGroup(raw.mdns(), raw.mdnsGroup()), artRules(raw.art()), raw.relay().enabled(), relayPort);
    }

    /**
     * The same settings with other outside art rules.
     *
     * @param rules the rules
     * @return the copy
     */
    public SonosSettings withArtRules(ArtRules rules) {
        return new SonosSettings(serverPort, eventPort, ssdpPort, advertiseIp, seedIps, household, volumeStep,
            maxVolume, maxVolumePerRoom, defaultCoordinator, favouritesRefresh, pins, mdns, mdnsGroup, rules,
            relayEnabled, relayPort);
    }

    /**
     * The cap of a room: its own, or the global one.
     *
     * @param key the room's key
     * @return the cap, 0 to 100
     */
    public int capOf(String key) {
        return maxVolumePerRoom.getOrDefault(key, maxVolume);
    }

    private static int relayPort(Raw raw) {
        int port = port("relay.port", raw.relay().port());
        if (port == raw.serverPort() || port == raw.eventPort()) {
            throw new IllegalArgumentException("sonos.relay.port must differ from server-port and event-port");
        }
        return port;
    }

    private static int port(String name, int value) {
        return range(name, value, 1, MAX_PORT);
    }

    private static int range(String name, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException("sonos." + name + " must be from " + min + " to " + max);
        }
        return value;
    }

    private static ArtRules artRules(Raw.Art art) {
        OutsideMode mode = OutsideMode.parse(art == null ? null : art.outside());
        Set<OutsideHost> hosts = new LinkedHashSet<>();
        for (String text : art == null || art.outsideHosts() == null ? List.<String>of() : art.outsideHosts()) {
            hosts.add(OutsideHost.parse(text == null ? null : text.strip()).orElseThrow(() ->
                new IllegalArgumentException("sonos.art.outside-hosts holds an entry that is not an allowed host "
                    + "name")));
        }
        return new ArtRules(mode, hosts);
    }

    private static InetAddress mdnsGroup(boolean mdns, String text) {
        if (!mdns) {
            return null;
        }
        InetAddress group = text != null && IPV4.matcher(text.trim()).matches() ? literal(text.trim()) : null;
        if (!(group instanceof Inet4Address)) {
            throw new IllegalArgumentException("sonos.mdns-group must be an IPv4 literal");
        }
        if (!group.isMulticastAddress()) {
            throw new IllegalArgumentException("sonos.mdns-group must be a multicast address");
        }
        if (!group.isMCLinkLocal()) {
            throw new IllegalArgumentException("sonos.mdns-group must be a link-local multicast address, as mDNS is");
        }
        return group;
    }

    private static Optional<InetAddress> advertise(String text) {
        return text == null || text.isBlank() ? Optional.empty() : Optional.of(ipv4("advertise-ip", text));
    }

    private static List<InetAddress> seeds(List<String> texts) {
        List<InetAddress> seeds = new ArrayList<>();
        for (String text : texts == null ? List.<String>of() : texts) {
            seeds.add(ipv4("seed-ips", text));
        }
        return List.copyOf(seeds);
    }

    private static InetAddress ipv4(String name, String text) {
        InetAddress address = text != null && IPV4.matcher(text.trim()).matches() ? literal(text.trim()) : null;
        if (!(address instanceof Inet4Address)) {
            throw new IllegalArgumentException("sonos." + name + " must be IPv4 literals such as 192.168.1.20");
        }
        return address;
    }

    private static InetAddress literal(String text) {
        try {
            return InetAddress.ofLiteral(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String household(String text) {
        String household = text == null ? "" : text.trim();
        if (!household.isEmpty() && !DeviceIds.isValid(household)) {
            throw new IllegalArgumentException("sonos.household must be blank or the 16 hex characters of a "
                + "household id from GET /v1/catalogue");
        }
        return household;
    }

    private static Map<String, Integer> caps(Map<String, Integer> raw) {
        Map<String, Integer> caps = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : (raw == null ? Map.<String, Integer>of() : raw).entrySet()) {
            if (!ResourceKey.isValid(entry.getKey())) {
                throw new IllegalArgumentException("sonos.max-volume-per-room has the key '" + entry.getKey()
                    + "', which is not valid: use a lowercase letter, then up to 31 lowercase letters, digits or "
                    + "underscores");
            }
            if (entry.getValue() == null) {
                throw new IllegalArgumentException("sonos.max-volume-per-room." + entry.getKey()
                    + " has no value: it must be from 0 to " + VOLUME_MAX);
            }
            caps.put(entry.getKey(), range("max-volume-per-room." + entry.getKey(), entry.getValue(), 0,
                VOLUME_MAX));
        }
        return Map.copyOf(caps);
    }

    private static ResourceKey coordinator(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        if (!ResourceKey.isValid(text.trim())) {
            throw new IllegalArgumentException("sonos.default-coordinator must be a room key: a lowercase letter, "
                + "then up to 31 lowercase letters, digits or underscores");
        }
        return ResourceKey.of(text.trim());
    }

    private static Duration refresh(Duration value) {
        if (value == null || value.compareTo(MIN_REFRESH) < 0 || value.compareTo(MAX_REFRESH) > 0) {
            throw new IllegalArgumentException("sonos.favourites-refresh must be from 1 minute to 1 day");
        }
        return value;
    }

    private static Collection<Map.Entry<String, String>> entries(Map<String, String> pins) {
        return pins == null ? List.of() : List.copyOf(pins.entrySet());
    }
}
