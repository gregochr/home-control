package org.gregochr.home.sonos.upnp;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.text.DeviceText;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.NonRoom;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads {@code GetZoneGroupState}'s answer (PLAN 5.3). It accepts both roots, {@code ZoneGroupState} (with its
 * {@code VanishedDevices}) and the older {@code ZoneGroups}.
 *
 * <p>Rooms are visible members. Invisible members, satellites and bridges ({@code IsZoneBridge="1"}, whatever
 * {@code Invisible} says) are recorded as non-rooms. A member whose {@code Location} the
 * {@link SpeakerEndpointPolicy} does not accept is dropped and logged once, by hashed id; if it is a group's
 * coordinator, the group's other members are kept with an unknown coordinator.
 */
public final class ZoneGroupStateParser {

    private static final Logger LOG = LoggerFactory.getLogger(ZoneGroupStateParser.class);
    private static final Pattern LOCATION = Pattern.compile(
        "http://(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3}):(\\d{1,5})/xml/device_description\\.xml");
    private static final int OCTETS = 4;
    private static final int MAX_OCTET = 255;
    private static final int MAX_PORT = 65_535;
    private static final int REASON_LENGTH = 64;
    private static final int MAX_REPORTED = 256;
    private static final String TRUE = "1";

    private final SpeakerEndpointPolicy policy;
    private final Set<String> reported = ConcurrentHashMap.newKeySet();

    /**
     * Creates a parser.
     *
     * @param policy which addresses a {@code Location} may name
     */
    public ZoneGroupStateParser(SpeakerEndpointPolicy policy) {
        this.policy = policy;
    }

    /**
     * Reads a zone group state.
     *
     * @param xml the {@code ZoneGroupState} text (already unescaped once by the SOAP or property set layer)
     * @return the topology
     * @throws XmlRejectedException if the document is rejected or is not a zone group state
     */
    public Topology parse(String xml) throws XmlRejectedException {
        XmlNode root = SecureXml.parse(xml);
        XmlNode zoneGroups = switch (root.name()) {
            case "ZoneGroupState" -> root.child("ZoneGroups")
                .orElseThrow(() -> new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE));
            case "ZoneGroups" -> root;
            default -> throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        };
        Map<PlayerId, Player> players = new LinkedHashMap<>();
        Map<PlayerId, NonRoom> nonRooms = new LinkedHashMap<>();
        List<Group> groups = new ArrayList<>();
        for (XmlNode zoneGroup : zoneGroups.children("ZoneGroup")) {
            readGroup(zoneGroup, players, nonRooms).ifPresent(groups::add);
        }
        List<NonRoom> nonRoomList = List.copyOf(nonRooms.values());
        return new Topology(List.copyOf(players.values()), groups, nonRoomList, vanished(root));
    }

    private Optional<Group> readGroup(XmlNode zoneGroup, Map<PlayerId, Player> players,
                                      Map<PlayerId, NonRoom> nonRooms) {
        List<PlayerId> members = new ArrayList<>();
        PlayerId listed = zoneGroup.attribute("Coordinator").flatMap(PlayerId::parse).orElse(null);
        for (XmlNode member : zoneGroup.children("ZoneGroupMember")) {
            readMember(member, listed, players, nonRooms).filter(id -> !members.contains(id)).ifPresent(members::add);
        }
        if (members.isEmpty()) {
            return Optional.empty();
        }
        PlayerId coordinator = Optional.ofNullable(listed).filter(members::contains).orElse(null);
        return Optional.of(new Group(coordinator, members));
    }

    /** Reads one member; returns its id if it is a room that was accepted. */
    private Optional<PlayerId> readMember(XmlNode member, PlayerId coordinator, Map<PlayerId, Player> players,
                                          Map<PlayerId, NonRoom> nonRooms) {
        Optional<PlayerId> id = member.attribute("UUID").flatMap(PlayerId::parse);
        if (id.isEmpty()) {
            reportOnce("invalid-id", "Ignoring a zone group member with an invalid id");
            return Optional.empty();
        }
        for (XmlNode satellite : member.children("Satellite")) {
            satellite.attribute("UUID").flatMap(PlayerId::parse)
                .ifPresent(satelliteId -> nonRooms.putIfAbsent(satelliteId,
                    nonRoom(satelliteId, NonRoom.Kind.SATELLITE, satellite, coordinator)));
        }
        if (TRUE.equals(member.attribute("IsZoneBridge").orElse(""))) {
            nonRooms.putIfAbsent(id.get(), new NonRoom(id.get(), NonRoom.Kind.BRIDGE));
            return Optional.empty();
        }
        if (TRUE.equals(member.attribute("Invisible").orElse(""))) {
            nonRooms.putIfAbsent(id.get(), nonRoom(id.get(), NonRoom.Kind.INVISIBLE, member, coordinator));
            return Optional.empty();
        }
        Optional<InetSocketAddress> address = member.attribute("Location").flatMap(this::address);
        String name = DeviceText.sanitize(member.attribute("ZoneName").orElse(""), DidlParser.TEXT_LENGTH).strip();
        if (address.isEmpty() || name.isEmpty()) {
            reportOnce(id.get().hashed(), "Ignoring zone group member " + id.get().hashed()
                + ": no acceptable address or name");
            return Optional.empty();
        }
        players.putIfAbsent(id.get(), new Player(id.get(), name, address.get(), bootSeq(member)));
        return id;
    }

    private NonRoom nonRoom(PlayerId id, NonRoom.Kind kind, XmlNode element, PlayerId coordinator) {
        InetSocketAddress address = element.attribute("Location").flatMap(this::address).orElse(null);
        return new NonRoom(id, kind, address, coordinator);
    }

    private List<VanishedDevice> vanished(XmlNode root) {
        List<VanishedDevice> vanished = new ArrayList<>();
        root.child("VanishedDevices").ifPresent(devices -> {
            for (XmlNode device : devices.children("Device")) {
                device.attribute("UUID").flatMap(PlayerId::parse).ifPresent(id -> {
                    String reason = DeviceText.sanitize(device.attribute("Reason").orElse(""), REASON_LENGTH).strip();
                    vanished.add(new VanishedDevice(id, reason.isEmpty() ? "unknown" : reason));
                });
            }
        });
        return vanished;
    }

    /** Reads {@code http://<ipv4>:<port>/xml/device_description.xml}; no name is ever resolved. */
    private Optional<InetSocketAddress> address(String location) {
        Matcher matcher = LOCATION.matcher(location);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        int[] octets = new int[OCTETS];
        for (int i = 0; i < OCTETS; i++) {
            octets[i] = Integer.parseInt(matcher.group(i + 1));
            if (octets[i] > MAX_OCTET) {
                return Optional.empty();
            }
        }
        int port = Integer.parseInt(matcher.group(OCTETS + 1));
        if (port < 1 || port > MAX_PORT) {
            return Optional.empty();
        }
        String literal = octets[0] + "." + octets[1] + "." + octets[2] + "." + octets[3];
        InetSocketAddress address = new InetSocketAddress(InetAddress.ofLiteral(literal), port);
        return policy.accepts(address) ? Optional.of(address) : Optional.empty();
    }

    private static long bootSeq(XmlNode member) {
        try {
            return Long.parseLong(member.attribute("BootSeq").orElse("0").strip());
        } catch (NumberFormatException e) {
            // A BootSeq that is not a number is treated as zero.
            return 0L;
        }
    }

    private void reportOnce(String key, String message) {
        if (reported.size() < MAX_REPORTED && reported.add(key)) {
            LOG.warn(message);
        }
    }
}
