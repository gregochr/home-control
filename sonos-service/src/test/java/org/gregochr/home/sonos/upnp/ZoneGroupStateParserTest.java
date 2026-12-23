package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;

import org.gregochr.home.sonos.device.NonRoom;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ZoneGroupStateParserTest {

    private final ZoneGroupStateParser parser = new ZoneGroupStateParser(SpeakerEndpointPolicy.production());

    private Topology fixture(String name) throws Exception {
        return parser.parse(Fixtures.text("topology/" + name + ".xml"));
    }

    private static String member(String location, String name) {
        return "<ZoneGroupState><ZoneGroups><ZoneGroup Coordinator='" + FakeIds.PLAYER_1 + "'>"
            + "<ZoneGroupMember UUID='" + FakeIds.PLAYER_1 + "' Location='" + location + "' ZoneName='" + name
            + "' BootSeq='4'/></ZoneGroup></ZoneGroups></ZoneGroupState>";
    }

    private static String good() {
        return "http://192.0.2.11:1400/xml/device_description.xml";
    }

    @Test
    void aStereoPairIsOneRoomAndTheInvisibleMemberIsNotARoom() throws Exception {
        Topology topology = fixture("stereo-pair");

        assertThat(topology.players()).extracting(Player::roomName).containsExactly("Lounge");
        assertThat(topology.nonRooms()).extracting(NonRoom::id, NonRoom::kind, NonRoom::coordinator)
            .containsExactly(tuple(FakeIds.player(2), NonRoom.Kind.INVISIBLE, FakeIds.player(1)));
        // The bonded player fetches a relayed stream itself, so its address counts as the room's.
        assertThat(topology.speakers()).hasSize(2).isEqualTo(topology.speakersWith(FakeIds.player(1)));
        assertThat(topology.nonRooms().get(0)).hasToString("NonRoom[kind=INVISIBLE]");
        assertThat(topology.groups()).hasSize(1);
        assertThat(topology.groups().get(0).coordinator()).isEqualTo(FakeIds.player(1));
        assertThat(topology.groups().get(0).members()).containsExactly(FakeIds.player(1));
    }

    @Test
    void aHomeTheatreRoomKeepsItsSatellitesAsNonRooms() throws Exception {
        Topology topology = fixture("home-theatre");

        assertThat(topology.players()).extracting(Player::roomName).containsExactly("Den");
        assertThat(topology.nonRooms()).extracting(NonRoom::id, NonRoom::kind, NonRoom::coordinator)
            .containsExactly(tuple(FakeIds.player(4), NonRoom.Kind.SATELLITE, FakeIds.player(3)),
                tuple(FakeIds.player(5), NonRoom.Kind.SATELLITE, FakeIds.player(3)));
        assertThat(topology.speakersWith(FakeIds.player(3))).hasSize(3);
    }

    @Test
    void aTwoRoomGroupHasOneCoordinatorAndBothMembersWithTheirAddresses() throws Exception {
        Topology topology = fixture("two-room-group");

        assertThat(topology.players()).extracting(Player::roomName).containsExactly("Kitchen", "Office");
        assertThat(topology.groups()).hasSize(1);
        assertThat(topology.groups().get(0).coordinator()).isEqualTo(FakeIds.player(5));
        assertThat(topology.groups().get(0).members()).containsExactly(FakeIds.player(5), FakeIds.player(6));
        Player kitchen = topology.player(FakeIds.player(5)).orElseThrow();
        assertThat(kitchen.address().getAddress().getHostAddress()).isEqualTo("192.0.2.15");
        assertThat(kitchen.address().getPort()).isEqualTo(1400);
        assertThat(kitchen.bootSeq()).isEqualTo(12);
        assertThat(topology.vanished()).isEmpty();
    }

    @Test
    void aStandaloneRoomIsAGroupOfOne() throws Exception {
        Topology topology = fixture("standalone");

        assertThat(topology.groupOf(FakeIds.player(7)).orElseThrow().members()).containsExactly(FakeIds.player(7));
    }

    @Test
    void theOlderZoneGroupsRootIsAccepted() throws Exception {
        Topology topology = fixture("older-root");

        assertThat(topology.players()).extracting(Player::roomName).containsExactly("Bed 2");
        assertThat(topology.vanished()).isEmpty();
    }

    @Test
    void aBridgeIsNeverARoomWhateverInvisibleSays() throws Exception {
        Topology topology = fixture("bridge");

        assertThat(topology.players()).extracting(Player::roomName).containsExactly("Lounge");
        assertThat(topology.nonRooms()).containsExactly(new NonRoom(FakeIds.player(9), NonRoom.Kind.BRIDGE));
        assertThat(topology.groupOf(FakeIds.player(9))).isEmpty();
    }

    @Test
    void aVanishedDeviceIsRecordedWithItsReason() throws Exception {
        Topology sleeping = fixture("vanished-sleeping");
        Topology other = fixture("vanished-other");

        assertThat(sleeping.vanished()).hasSize(1);
        assertThat(sleeping.vanished().get(0).id()).isEqualTo(FakeIds.player(8));
        assertThat(sleeping.vanished().get(0).reason()).isEqualTo("sleeping");
        assertThat(sleeping.vanished().get(0).sleeping()).isTrue();
        assertThat(other.vanished().get(0).reason()).isEqualTo("powered off");
        assertThat(other.vanished().get(0).sleeping()).isFalse();
    }

    @Test
    void aVanishedDeviceWithNoReasonIsUnknownAndOneWithABadIdIsIgnored() throws Exception {
        Topology topology = parser.parse("<ZoneGroupState><ZoneGroups/><VanishedDevices>"
            + "<Device UUID='" + FakeIds.PLAYER_8 + "'/><Device UUID='nonsense' Reason='x'/>"
            + "</VanishedDevices></ZoneGroupState>");

        assertThat(topology.vanished()).hasSize(1);
        assertThat(topology.vanished().get(0).reason()).isEqualTo("unknown");
    }

    @Test
    void aMemberWithABadLocationIsDroppedAndLoggedOnceByHashedId() throws Exception {
        try (LogCapture log = new LogCapture(ZoneGroupStateParser.class)) {
            Topology topology = fixture("bad-location-member");
            fixture("bad-location-member");

            assertThat(topology.players()).extracting(Player::roomName).containsExactly("Lounge");
            assertThat(topology.groups().get(0).members()).containsExactly(FakeIds.player(1));
            assertThat(log.messages()).containsExactly("Ignoring zone group member " + FakeIds.player(2).hashed()
                + ": no acceptable address or name");
            assertThat(String.join(" ", log.everything())).doesNotContain("203.0.113").doesNotContain("RINCON_");
        }
    }

    @Test
    void aCoordinatorWithABadLocationLeavesItsMembersWithAnUnknownCoordinator() throws Exception {
        Topology topology = fixture("bad-location-coordinator");

        assertThat(topology.players()).extracting(Player::roomName).containsExactly("Office");
        assertThat(topology.groups()).hasSize(1);
        assertThat(topology.groups().get(0).coordinator()).isNull();
        assertThat(topology.groups().get(0).members()).containsExactly(FakeIds.player(4));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://192.0.2.11:1400/xml/device_description.xml",
        "http://192.0.2.11:1401/xml/device_description.xml", "http://192.0.2.11:1400/xml/other.xml",
        "http://speaker.example.com:1400/xml/device_description.xml", "http://192.0.2.11/xml/device_description.xml",
        "http://127.0.0.1:1400/xml/device_description.xml", "http://192.0.2.11:1400/xml/device_description.xml?x=1",
        "nonsense", ""})
    void aLocationThatIsNotAnAcceptableSpeakerAddressDropsTheMember(String location) throws Exception {
        assertThat(parser.parse(member(location, "Lounge")).players()).isEmpty();
    }

    @Test
    void anOctetOverTwoFiftyFiveOrAPortOutOfRangeDropsTheMember() throws Exception {
        String octet = "http://" + 256 + ".0.2.11:1400/xml/device_description.xml";
        String zero = "http://192.0.2.11:" + 0 + "/xml/device_description.xml";
        String big = "http://192.0.2.11:" + 65_536 + "/xml/device_description.xml";

        assertThat(parser.parse(member(octet, "Lounge")).players()).isEmpty();
        assertThat(parser.parse(member(zero, "Lounge")).players()).isEmpty();
        assertThat(parser.parse(member(big, "Lounge")).players()).isEmpty();
    }

    @Test
    void theLastOctetAndPortThatAreInRangeAreAccepted() throws Exception {
        ZoneGroupStateParser anything = new ZoneGroupStateParser(address -> true);
        String edge = "http://" + 255 + ".0.2." + 255 + ":" + 65_535 + "/xml/device_description.xml";

        Player player = anything.parse(member(edge, "Lounge")).players().get(0);

        assertThat(player.address().getPort()).isEqualTo(65_535);
        assertThat(player.address().getAddress().getAddress()).containsExactly((byte) 255, (byte) 0, (byte) 2,
            (byte) 255);
    }

    @Test
    void aTestPolicyCanListItsFakePortsOnLoopback() throws Exception {
        ZoneGroupStateParser testParser = new ZoneGroupStateParser(address -> address.getAddress().isLoopbackAddress()
            && address.getPort() == 4_321);

        Topology topology = testParser.parse(member("http://127.0.0.1:4321/xml/device_description.xml", "Lounge"));

        assertThat(topology.players().get(0).address())
            .isEqualTo(new InetSocketAddress(InetAddress.getLoopbackAddress(), 4_321));
    }

    @Test
    void aMemberWithABadIdIsSkippedAndALogLineSaysSo() throws Exception {
        try (LogCapture log = new LogCapture(ZoneGroupStateParser.class)) {
            Topology topology = parser.parse("<ZoneGroups><ZoneGroup Coordinator='" + FakeIds.PLAYER_1 + "'>"
                + "<ZoneGroupMember UUID='bad' Location='" + good() + "' ZoneName='Lounge'/>"
                + "<ZoneGroupMember UUID='" + FakeIds.PLAYER_3 + "' Location='" + good() + "' ZoneName='Den'/>"
                + "</ZoneGroup></ZoneGroups>");

            assertThat(topology.players()).extracting(Player::roomName).containsExactly("Den");
            assertThat(topology.groups().get(0).coordinator()).isNull();
            assertThat(log.messages()).contains("Ignoring a zone group member with an invalid id");
        }
    }

    @Test
    void aBadMemberIsLoggedOncePerPlayerAndAtMostTwoHundredFiftySixTimes() throws Exception {
        StringBuilder members = new StringBuilder("<ZoneGroups><ZoneGroup>");
        for (int i = 1; i <= 300; i++) {
            members.append("<ZoneGroupMember UUID='").append(String.format("RINCON_%012X01400", i))
                .append("' Location='nonsense' ZoneName='Lounge'/>");
        }
        members.append("</ZoneGroup></ZoneGroups>");
        try (LogCapture log = new LogCapture(ZoneGroupStateParser.class)) {
            parser.parse(members.toString());
            parser.parse(members.toString());

            assertThat(log.messages()).hasSize(256).doesNotHaveDuplicates();
        }
    }

    @Test
    void aMemberWithABlankNameIsSkipped() throws Exception {
        assertThat(parser.parse(member(good(), "   ")).players()).isEmpty();
    }

    @Test
    void aGroupWithNoRoomsIsDroppedAndADuplicateMemberIsKeptOnce() throws Exception {
        Topology topology = parser.parse("<ZoneGroups><ZoneGroup Coordinator='" + FakeIds.PLAYER_1 + "'>"
            + "<ZoneGroupMember UUID='" + FakeIds.PLAYER_1 + "' Location='nonsense' ZoneName='Lounge'/></ZoneGroup>"
            + "<ZoneGroup Coordinator='" + FakeIds.PLAYER_2 + "'>"
            + "<ZoneGroupMember UUID='" + FakeIds.PLAYER_2 + "' Location='" + good() + "' ZoneName='Den'/>"
            + "<ZoneGroupMember UUID='" + FakeIds.PLAYER_2 + "' Location='" + good() + "' ZoneName='Den'/>"
            + "</ZoneGroup></ZoneGroups>");

        assertThat(topology.groups()).hasSize(1);
        assertThat(topology.groups().get(0).members()).containsExactly(FakeIds.player(2));
        assertThat(topology.players()).hasSize(1);
    }

    @Test
    void theRoomNameIsCleanedAndCut() throws Exception {
        String name = "Lou$(nge" + "x".repeat(300);

        Topology topology = parser.parse(member(good(), name));

        assertThat(topology.players().get(0).roomName()).startsWith("Lounge").hasSize(200).doesNotContain("$(");
    }

    @Test
    void aBootSeqThatIsNotANumberIsZero() throws Exception {
        assertThat(parser.parse(member(good(), "Lounge").replace("'4'", "'abc'")).players().get(0).bootSeq())
            .isZero();
        assertThat(parser.parse(member(good(), "Lounge")).players().get(0).bootSeq()).isEqualTo(4);
    }

    @Test
    void aDocumentThatIsNotAZoneGroupStateIsRejected() {
        assertThatThrownBy(() -> parser.parse("<other/>")).isInstanceOfSatisfying(XmlRejectedException.class,
            e -> assertThat(e.rejection()).isEqualTo(Rejection.UNEXPECTED_STRUCTURE));
        assertThatThrownBy(() -> parser.parse("<ZoneGroupState/>")).isInstanceOfSatisfying(
            XmlRejectedException.class, e -> assertThat(e.rejection()).isEqualTo(Rejection.UNEXPECTED_STRUCTURE));
    }
}
