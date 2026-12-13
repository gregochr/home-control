package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Optional;

import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.Test;

class SsdpRepliesTest {

    private static final String PATH = "/xml/device_description.xml";
    private static final SpeakerEndpointPolicy ANY_1400 = address -> address.getPort() == 1400;

    private static String reply(String location) {
        return Fixtures.text("ssdp/reply.txt").replace("@LOCATION@", location).replace("@PLAYER@", FakeIds.PLAYER_1)
            .replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1);
    }

    private static String location(InetAddress host, int port) {
        return "http://" + host.getHostAddress() + ":" + port + PATH;
    }

    @Test
    void aGoodReplyIsAccepted() {
        InetAddress source = Ip.doc(10);
        Optional<SsdpReplies.Found> found = SsdpReplies.parse(reply(location(source, 1400)), source, ANY_1400);
        assertThat(found).isPresent();
        assertThat(found.get().id()).isEqualTo(FakeIds.player(1));
        assertThat(found.get().household()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(found.get().address()).isEqualTo(new InetSocketAddress(source, 1400));
    }

    @Test
    void foundNeverPrintsAnAddress() {
        InetAddress source = Ip.doc(10);
        SsdpReplies.Found found = SsdpReplies.parse(reply(location(source, 1400)), source, ANY_1400).orElseThrow();
        assertThat(found.toString()).doesNotContain("192.0.2").doesNotContain(FakeIds.PLAYER_1);
    }

    @Test
    void headerNamesAreCaseInsensitiveAndCrLfIsAccepted() {
        InetAddress source = Ip.doc(10);
        String text = reply(location(source, 1400)).replace("LOCATION", "Location").replace("\n", "\r\n");
        assertThat(SsdpReplies.parse(text, source, ANY_1400)).isPresent();
    }

    @Test
    void aReplyThatIsNotA200IsDropped() {
        InetAddress source = Ip.doc(10);
        String text = reply(location(source, 1400)).replace("HTTP/1.1 200 OK", "HTTP/1.1 500 Oops");
        assertThat(SsdpReplies.parse(text, source, ANY_1400)).isEmpty();
    }

    @Test
    void aLocationNamingAnotherHostThanTheSourceIsDropped() {
        assertThat(SsdpReplies.parse(reply(location(Ip.doc(11), 1400)), Ip.doc(10), ANY_1400)).isEmpty();
    }

    @Test
    void aLocationWithTheWrongPathIsDropped() {
        InetAddress source = Ip.doc(10);
        String text = reply(location(source, 1400).replace(PATH, "/other.xml"));
        assertThat(SsdpReplies.parse(text, source, ANY_1400)).isEmpty();
    }

    @Test
    void aLocationWithAHostNameIsDropped() {
        InetAddress source = Ip.doc(10);
        assertThat(SsdpReplies.parse(reply("http://speaker.invalid:1400" + PATH), source, ANY_1400)).isEmpty();
    }

    @Test
    void aPortTheSpeakerPolicyRefusesIsDropped() {
        InetAddress source = Ip.doc(10);
        assertThat(SsdpReplies.parse(reply(location(source, 1401)), source, ANY_1400)).isEmpty();
    }

    @Test
    void aPortAbove65535IsDropped() {
        InetAddress source = Ip.doc(10);
        SpeakerEndpointPolicy any = address -> true;
        assertThat(SsdpReplies.parse(reply(location(source, 99999)), source, any)).isEmpty();
    }

    @Test
    void theProductionPolicyDropsALoopbackSource() {
        InetAddress source = InetAddress.getLoopbackAddress();
        assertThat(SsdpReplies.parse(reply(location(source, 1400)), source, SpeakerEndpointPolicy.production()))
            .isEmpty();
    }

    @Test
    void aReplyWithNoLocationIsDropped() {
        InetAddress source = Ip.doc(10);
        String text = reply(location(source, 1400)).replaceAll("(?m)^LOCATION.*\n", "");
        assertThat(SsdpReplies.parse(text, source, ANY_1400)).isEmpty();
    }

    @Test
    void aReplyWithNoOrABadUsnIsDropped() {
        InetAddress source = Ip.doc(10);
        String good = reply(location(source, 1400));
        assertThat(SsdpReplies.parse(good.replaceAll("(?m)^USN.*\n", ""), source, ANY_1400)).isEmpty();
        assertThat(SsdpReplies.parse(good.replace("uuid:RINCON_", "uuid:OTHER_"), source, ANY_1400)).isEmpty();
    }

    @Test
    void aReplyWithNoOrABadHouseholdIsDropped() {
        InetAddress source = Ip.doc(10);
        String good = reply(location(source, 1400));
        assertThat(SsdpReplies.parse(good.replaceAll("(?m)^X-RINCON-HOUSEHOLD.*$", ""), source, ANY_1400))
            .isEmpty();
        assertThat(SsdpReplies.parse(good.replace(FakeIds.HOUSEHOLD_1, "bad household!"), source, ANY_1400))
            .isEmpty();
    }

    @Test
    void linesWithoutAColonAreIgnored() {
        InetAddress source = Ip.doc(10);
        String text = reply(location(source, 1400)) + "\nno colon here\n: leading colon\n";
        assertThat(SsdpReplies.parse(text, source, ANY_1400)).isPresent();
    }

    @Test
    void foundPrintsTheHashedHouseholdAndNotTheRawOne() {
        InetAddress source = Ip.doc(10);
        SsdpReplies.Found found = SsdpReplies.parse(reply(location(source, 1400)), source, ANY_1400).orElseThrow();
        assertThat(found.toString()).contains(HouseholdIds.hashed(FakeIds.HOUSEHOLD_1))
            .doesNotContain(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void aDatagramWithNoStatusLineIsDroppedNotAnError() {
        InetAddress source = Ip.doc(10);
        for (String text : new String[] {"", "\r\n", "\n\n", "\n", "\r\n\r\n", "   ", " \t\r\n  ", ":", "::\n:"}) {
            assertThat(SsdpReplies.parse(text, source, ANY_1400)).as("[" + text.strip() + "]").isEmpty();
        }
    }

    private static SsdpReplies.Rejection rejection(String text, InetAddress source, SpeakerEndpointPolicy policy) {
        return ((SsdpReplies.Outcome.Rejected) SsdpReplies.read(text, source, policy)).reason();
    }

    @Test
    void theRealReplyShapeWithCrLfLinesAndExtraHeadersIsAccepted() {
        InetAddress source = Ip.doc(10);
        String text = String.join("\r\n", "HTTP/1.1 200 OK", "CACHE-CONTROL: max-age = 1800", "EXT:",
            "LOCATION: " + location(source, 1400), "SERVER: Linux UPnP/1.0 Sonos/00.0-00000 (ZPS0)",
            "ST: urn:schemas-upnp-org:device:ZonePlayer:1",
            "USN: uuid:" + FakeIds.PLAYER_1 + "::urn:schemas-upnp-org:device:ZonePlayer:1",
            "X-RINCON-BOOTSEQ: 1", "BOOTID.UPNP.ORG: 1", "X-RINCON-HOUSEHOLD: " + FakeIds.HOUSEHOLD_1,
            "HOUSEHOLD.SMARTSPEAKER.AUDIO: " + FakeIds.HOUSEHOLD_1 + ".0", "", "");
        SsdpReplies.Outcome outcome = SsdpReplies.read(text, source, SpeakerEndpointPolicy.production());
        assertThat(outcome).isInstanceOf(SsdpReplies.Outcome.Accepted.class);
        assertThat(((SsdpReplies.Outcome.Accepted) outcome).found().address())
            .isEqualTo(new InetSocketAddress(source, 1400));
    }

    @Test
    void anIpv4MappedSourceIsRejectedAsAMismatchHereAndIsNormalisedBeforeItGetsHere() {
        InetAddress source = Ip.doc(10);
        InetAddress mapped = Ip.mapped(source);
        String text = reply(location(source, 1400));
        assertThat(rejection(text, mapped, ANY_1400)).isEqualTo(SsdpReplies.Rejection.SOURCE);
        assertThat(SsdpReplies.parse(text, new SsdpChannel.Packet(mapped, text).source(), ANY_1400)).isPresent();
    }

    @Test
    void eachRejectionNamesTheFirstCheckThatFailed() {
        InetAddress source = Ip.doc(10);
        String good = reply(location(source, 1400));
        assertThat(rejection("garbage", source, ANY_1400)).isEqualTo(SsdpReplies.Rejection.STATUS);
        assertThat(rejection(good.replaceAll("(?m)^LOCATION.*\n", ""), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.LOCATION_MISSING);
        assertThat(rejection(reply("http://speaker.invalid:1400" + PATH), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.LOCATION_HOST);
        assertThat(rejection(reply(location(Ip.doc(11), 1400)), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.SOURCE);
        assertThat(rejection(reply(location(source, 99999)), source, address -> true))
            .isEqualTo(SsdpReplies.Rejection.PORT);
        assertThat(rejection(reply(location(source, 1401)), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.ENDPOINT);
        assertThat(rejection(good.replace("uuid:RINCON_", "uuid:OTHER_"), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.USN);
        assertThat(rejection(good.replaceAll("(?m)^USN.*\n", ""), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.USN);
        assertThat(rejection(good.replaceAll("(?m)^X-RINCON-HOUSEHOLD.*$", ""), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.HOUSEHOLD);
        assertThat(rejection(good.replace(FakeIds.HOUSEHOLD_1, "bad household!"), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.HOUSEHOLD);
    }

    @Test
    void thePortBoundaryIs65535() {
        InetAddress source = Ip.doc(10);
        SpeakerEndpointPolicy any = address -> true;
        assertThat(SsdpReplies.parse(reply(location(source, 65535)), source, any)).isPresent();
        assertThat(rejection(reply(location(source, 65536)), source, any)).isEqualTo(SsdpReplies.Rejection.PORT);
    }

    @Test
    void aRejectionNeverHoldsAnythingTheReplySaid() {
        InetAddress source = Ip.doc(10);
        SsdpReplies.Outcome outcome = SsdpReplies.read(reply(location(Ip.doc(11), 1400)), source, ANY_1400);
        assertThat(outcome.toString()).doesNotContain("192.0.2").doesNotContain(FakeIds.PLAYER_1)
            .doesNotContain(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void aHeaderWithNoColonOrNoNameIsIgnoredAndTheRestStillRead() {
        InetAddress source = Ip.doc(10);
        String good = reply(location(source, 1400));
        String noisy = good.replaceFirst("\r?\n", "\r\nno colon here\r\n: no name\r\n");
        assertThat(SsdpReplies.parse(noisy, source, ANY_1400)).isPresent();
    }

    private static void assertRejected(String location, SsdpReplies.Rejection expected) {
        InetAddress source = Ip.doc(10);
        assertThat(rejection(reply(location), source, ANY_1400)).as("[" + location + "]").isEqualTo(expected);
        assertThat(SsdpReplies.parse(reply(location), source, ANY_1400)).isEmpty();
    }

    @Test
    void aMissingLocationIsLocationMissing() {
        InetAddress source = Ip.doc(10);
        String text = reply(location(source, 1400)).replaceAll("(?m)^LOCATION.*\n", "");
        assertThat(rejection(text, source, ANY_1400)).isEqualTo(SsdpReplies.Rejection.LOCATION_MISSING);
    }

    @Test
    void anEmptyLocationIsLocationMissing() {
        assertRejected("", SsdpReplies.Rejection.LOCATION_MISSING);
        assertRejected("   ", SsdpReplies.Rejection.LOCATION_MISSING);
    }

    @Test
    void aWrongSchemeIsLocationScheme() {
        String rest = "192.0.2.10:1400" + PATH;
        assertRejected("HTTP://" + rest, SsdpReplies.Rejection.LOCATION_SCHEME);
        assertRejected("https://" + rest, SsdpReplies.Rejection.LOCATION_SCHEME);
        assertRejected("x http://" + rest, SsdpReplies.Rejection.LOCATION_SCHEME);
        assertRejected("http:/" + rest, SsdpReplies.Rejection.LOCATION_SCHEME);
        assertRejected("http://", SsdpReplies.Rejection.LOCATION_HOST);
    }

    @Test
    void aHostThatIsNotADottedQuadIsLocationHost() {
        assertRejected("http://speaker.invalid:1400" + PATH, SsdpReplies.Rejection.LOCATION_HOST);
        assertRejected("http://" + "[2001:db8::1]:1400" + PATH, SsdpReplies.Rejection.LOCATION_HOST);
        assertRejected("http://192.0.2.10%eth0:1400" + PATH, SsdpReplies.Rejection.LOCATION_HOST);
        assertRejected("http://:1400" + PATH, SsdpReplies.Rejection.LOCATION_HOST);
        assertRejected("http://192.0.2.10.5:1400" + PATH, SsdpReplies.Rejection.LOCATION_HOST);
        assertRejected("http://192.0.2.1000:1400" + PATH, SsdpReplies.Rejection.LOCATION_HOST);
    }

    @Test
    void aMissingOrMalformedPortIsLocationPortForm() {
        assertRejected("http://192.0.2.10" + PATH, SsdpReplies.Rejection.LOCATION_PORT_FORM);
        assertRejected("http://192.0.2.10:" + PATH, SsdpReplies.Rejection.LOCATION_PORT_FORM);
        assertRejected("http://192.0.2.10:abc" + PATH, SsdpReplies.Rejection.LOCATION_PORT_FORM);
        assertRejected("http://192.0.2.10:140a" + PATH, SsdpReplies.Rejection.LOCATION_PORT_FORM);
        assertRejected("http://192.0.2.10:123456" + PATH, SsdpReplies.Rejection.LOCATION_PORT_FORM);
        assertRejected("http://192.0.2.10:-1" + PATH, SsdpReplies.Rejection.LOCATION_PORT_FORM);
        assertRejected("http://192.0.2.10:1400:1" + PATH, SsdpReplies.Rejection.LOCATION_PORT_FORM);
    }

    @Test
    void aWrongPathOrTrailingTextIsLocationPath() {
        String base = "http://192.0.2.10:1400";
        assertRejected(base + "/other.xml", SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base + PATH + "/", SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base + PATH + "?x=1", SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base + PATH + "#f", SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base + PATH + " x", SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base + "/XML/DEVICE_DESCRIPTION.XML", SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base, SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base + "/", SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base + "?x=1", SsdpReplies.Rejection.LOCATION_PATH);
        assertRejected(base + "#f", SsdpReplies.Rejection.LOCATION_PATH);
    }

    @Test
    void locationChecksRunInOrderSchemeHostPortPath() {
        assertRejected("HTTP://speaker.invalid/x", SsdpReplies.Rejection.LOCATION_SCHEME);
        assertRejected("http://speaker.invalid/x", SsdpReplies.Rejection.LOCATION_HOST);
        assertRejected("http://192.0.2.10/x", SsdpReplies.Rejection.LOCATION_PORT_FORM);
        assertRejected("http://192.0.2.10:1400/x", SsdpReplies.Rejection.LOCATION_PATH);
    }

    @Test
    void sourceAndPortChecksStillFollowALocationThatIsWellFormed() {
        InetAddress source = Ip.doc(10);
        assertThat(rejection(reply(location(Ip.doc(11), 99999)), source, address -> true))
            .isEqualTo(SsdpReplies.Rejection.SOURCE);
        assertThat(rejection(reply(location(source, 99999)), source, address -> true))
            .isEqualTo(SsdpReplies.Rejection.PORT);
        assertThat(rejection(reply("http://203.0.113.99:1400" + PATH), source, ANY_1400))
            .isEqualTo(SsdpReplies.Rejection.SOURCE);
        assertThat(rejection(reply(location(source, 0)), source, address -> false))
            .isEqualTo(SsdpReplies.Rejection.ENDPOINT);
    }

    @Test
    void theValidFormsAreStillAccepted() {
        InetAddress source = Ip.doc(10);
        assertThat(SsdpReplies.parse(reply(location(source, 1400)), source, ANY_1400)).isPresent();
        assertThat(SsdpReplies.parse(reply(location(source, 1)), source, address -> true)).isPresent();
        assertThat(SsdpReplies.parse(reply(location(source, 65535)), source, address -> true)).isPresent();
        assertThat(SsdpReplies.parse(reply("  " + location(source, 1400) + "  "), source, ANY_1400)).isPresent();
    }

    @Test
    void aLocationRejectionNeverHoldsAnyPartOfTheValue() {
        InetAddress source = Ip.doc(10);
        SsdpReplies.Outcome outcome = SsdpReplies.read(reply("http://speaker.invalid:1400/secret.xml"), source,
            ANY_1400);
        assertThat(outcome.toString()).doesNotContain("speaker").doesNotContain("secret").doesNotContain("1400");
    }
}
