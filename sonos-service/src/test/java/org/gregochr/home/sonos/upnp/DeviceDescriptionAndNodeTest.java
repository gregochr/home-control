package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Fixtures;
import org.junit.jupiter.api.Test;

class DeviceDescriptionAndNodeTest {

    @Test
    void aDeviceDescriptionGivesTheModelAndTheUdnAndPrintsOnlyTheModel() throws Exception {
        DeviceDescription description = DeviceDescriptionParser.parse(Fixtures.text("device-description.xml"));

        assertThat(description.modelName()).isEqualTo("Fake Player One");
        assertThat(description.udn()).isEqualTo("uuid:RINCON_00000000000101400");
        assertThat(description.toString()).isEqualTo("DeviceDescription[modelName=Fake Player One]");
    }

    @Test
    void aDescriptionWithoutADeviceOrAUdnIsRejected() {
        assertThat(assertThrows(XmlRejectedException.class, () -> DeviceDescriptionParser.parse("<root/>"))
            .rejection()).isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
        assertThat(assertThrows(XmlRejectedException.class,
            () -> DeviceDescriptionParser.parse("<root><device><modelName>x</modelName></device></root>"))
            .rejection()).isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
        assertThat(assertThrows(XmlRejectedException.class,
            () -> DeviceDescriptionParser.parse("<root><device><UDN>  </UDN></device></root>")).rejection())
            .isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
    }

    @Test
    void aMissingModelIsEmptyAndALongOneIsCut() throws Exception {
        assertThat(DeviceDescriptionParser.parse("<root><device><UDN>uuid:x</UDN></device></root>").modelName())
            .isEmpty();
        assertThat(DeviceDescriptionParser.parse("<root><device><UDN>uuid:x</UDN><modelName>" + "m".repeat(400)
            + "</modelName></device></root>").modelName()).hasSize(200);
    }

    @Test
    void aNodeFindsItsChildrenAttributesAndText() {
        XmlNode leaf = new XmlNode("leaf", Map.of("a", "1"), "text", List.of());
        XmlNode other = new XmlNode("other", Map.of(), "", List.of());
        XmlNode second = new XmlNode("leaf", Map.of(), "again", List.of());
        XmlNode root = new XmlNode("root", Map.of(), "", List.of(leaf, other, second));

        assertThat(root.child("leaf")).contains(leaf);
        assertThat(root.child("missing")).isEmpty();
        assertThat(root.children("leaf")).containsExactly(leaf, second);
        assertThat(root.children("missing")).isEmpty();
        assertThat(root.descend("leaf")).contains(leaf);
        assertThat(root.descend("other", "x")).isEmpty();
        assertThat(root.descend()).contains(root);
        assertThat(leaf.attribute("a")).contains("1");
        assertThat(leaf.attribute("b")).isEmpty();
        assertThat(root.childText("leaf")).contains("text");
        assertThat(root.childText("missing")).isEmpty();
    }

    @Test
    void aNodePrintsOnlyItsName() {
        XmlNode node = new XmlNode("leaf", Map.of("a", "secret-attribute"), "secret-text",
            List.of(new XmlNode("child", Map.of(), "secret-child", List.of())));

        assertThat(node.toString()).isEqualTo("XmlNode[leaf]");
    }

    @Test
    void aNodeCopiesItsCollectionsAndRejectsMissingParts() {
        assertThatThrownBy(() -> new XmlNode("n", null, "", List.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new XmlNode("n", Map.of(), "", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new XmlNode("n", Map.of(), "", List.of()).children().add(null))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void anExceptionNamesOnlyItsReasonAndAnEnumMapsToTheBadReason() {
        XmlRejectedException e = new XmlRejectedException(Rejection.TOO_DEEP);

        assertThat(e.getMessage()).isEqualTo("Document rejected: TOO_DEEP");
        assertThat(e.getCause()).isNull();
        assertThatThrownBy(() -> new XmlRejectedException(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void recordsBuiltFromFixturesNeverPrintUrisMetadataOrAddresses() throws Exception {
        Favourite favourite = BrowseParser.parse(Map.of("Result", Fixtures.text("browse/favourites-all.xml"),
            "NumberReturned", "19", "TotalMatches", "19")).favourites().get(0);
        Topology topology = new ZoneGroupStateParser(SpeakerEndpointPolicy.production())
            .parse(Fixtures.text("topology/two-room-group.xml"));
        Player player = topology.players().get(0);
        PlayerReport report = new LastChangeParser(new TransportStates())
            .parse(Fixtures.text("lastchange/avtransport-queue.xml"));
        StreamTarget stream = new StreamTarget("x-rincon-mp3radio://stream.example.com/live", "Radio 1");

        List<String> printed = List.of(favourite.toString(), player.toString(), report.toString(),
            stream.toString(), player.id().toString());

        for (String text : printed) {
            assertThat(text).doesNotContain("x-sonos").doesNotContain("stream.example.com")
                .doesNotContain("RINCON").doesNotContain("192.0.2").doesNotContain("DIDL-Lite")
                .doesNotContain("SA_RINCON").doesNotContain("flags=");
        }
        assertThat(favourite.toString()).contains("INSTANT_PLAY");
        assertThat(favourite.type()).isEqualTo(FavouriteType.INSTANT_PLAY);
        assertThat(report.toString()).contains("PLAYING").contains("track=Present");
    }
}
