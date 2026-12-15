package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The scanner finds what it should and passes what it should. Every positive sample is built at run time from
 * random digits, so no real-looking identifier is committed anywhere.
 */
class SonosFixtureScannerTest {

    private static final String HEX = "0123456789abcdef";

    /** A bound on CPU work (a scan that backtracks takes minutes), not a wait for a thread: not patience. */
    private static final Duration LINEAR_TIME_BOUND = Duration.ofSeconds(10);

    private final Random random = new Random(20_261_207L);

    private String hex(int length) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < length; i++) {
            out.append(HEX.charAt(random.nextInt(HEX.length())));
        }
        // A run of all zeros would be the fake form, so the first digit is never zero.
        out.setCharAt(0, HEX.charAt(1 + random.nextInt(HEX.length() - 1)));
        return out.toString();
    }

    @Test
    void everyFileIsScannedWhateverItsExtensionAndABinaryOneFails(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("notes.weird"), element("friendlyName", "Zzyzx Cabin"));
        byte[] binary = {(byte) 0x89, 'P', 'N', 'G', (byte) 0xff, (byte) 0xfe};
        Files.write(directory.resolve("picture.bin"), binary);
        Files.writeString(directory.resolve("clean"), "nothing to see");

        assertThat(SonosFixtureScanner.filesUnder(directory)).extracting(path -> path.getFileName().toString())
            .containsExactly("clean", "notes.weird", "picture.bin");
        assertThat(SonosFixtureScanner.problemsIn(directory.resolve("notes.weird"), true)).isNotEmpty();
        assertThat(SonosFixtureScanner.problemsIn(directory.resolve("picture.bin"), true))
            .containsExactly("not valid UTF-8, so it cannot be scanned");
        assertThat(SonosFixtureScanner.problemsIn(directory.resolve("clean"), true)).isEmpty();
    }

    private static String element(String name, String value) {
        return "<" + name + ">" + value + "</" + name + ">";
    }

    private static List<String> problems(String text) {
        return SonosFixtureScanner.problems(text, true);
    }

    private static void assertFinds(String text, String fragment) {
        assertThat(problems(text)).as(text).anyMatch(problem -> problem.contains(fragment));
    }

    @Test
    void findsAPlayerIdThatIsNotFake() {
        assertFinds("x-rincon:RINCON_" + hex(12) + "01400", "player id");
        assertFinds("rincon_" + hex(12) + "01400", "player id");
        assertFinds("uuid:RINCON_" + hex(12) + "01400_sub0000000001", "player id");
    }

    @Test
    void acceptsTheFakePlayerIdsAndTheirSids() {
        for (String id : FakeIds.PLAYERS) {
            assertThat(problems("x-rincon:" + id + " uuid:" + id + "_sub0000000001")).as(id).isEmpty();
        }
    }

    @Test
    void findsAHouseholdThatIsNotFake() {
        assertFinds("Sonos_" + hex(16), "household");
        assertThat(problems(FakeIds.HOUSEHOLD_1 + " " + FakeIds.HOUSEHOLD_2)).isEmpty();
    }

    @Test
    void findsAHardwareAddressWithAnySeparator() {
        String octets = hex(2) + ":" + hex(2) + ":" + hex(2) + ":" + hex(2) + ":" + hex(2) + ":" + hex(2);
        assertFinds(octets, "6-octet");
        assertFinds(octets.replace(':', '-'), "6-octet");
        assertFinds(octets.replace(':', '.'), "6-octet");
        assertFinds(octets + ":" + hex(2) + ":" + hex(2), "8-octet");
        assertFinds("mac " + hex(12) + " ", "12-character");
    }

    @Test
    void findsARealSerialNumberAndAcceptsTheFakeForm() {
        assertFinds(element("serialNum", hex(2) + "-" + hex(2) + "-00-00-00-01:A"), "serial");
        assertThat(problems("<serialNum>00-00-00-00-00-01:A</serialNum>")).isEmpty();
        assertThat(problems("00-00-00-00-00-09:B")).isEmpty();
    }

    @Test
    void findsAnAddressOutsideTheDocumentationRanges() {
        assertFinds("http://" + 10 + ".1.2.3:1400/", "IPv4");
        assertFinds("host " + 192 + ".168.1.20 ", "IPv4");
        assertThat(problems("192.0.2.15 198.51.100.7 203.0.113.250")).isEmpty();
    }

    @Test
    void acceptsTheMdnsAndSsdpGroupsAndNoOtherMulticastAddress() {
        assertThat(problems("224.0.0.251")).isEmpty();
        assertThat(problems("239.255.255.250")).isEmpty();
        assertFinds("group " + 224 + ".0.0.252", "IPv4");
        assertFinds("group " + 224 + ".0.1.1", "IPv4");
    }

    @Test
    void aLoopbackAddressIsAllowedInTestSourcesAndNeverInFixtures() {
        assertThat(SonosFixtureScanner.problems("http://" + 127 + ".0.0.1:8080/x", false)).isEmpty();
        assertThat(SonosFixtureScanner.problems("http://" + 127 + ".0.0.1:8080/x", true)).isNotEmpty();
    }

    @Test
    void findsAnIpv6AddressOtherThanLoopbackAndTheDocumentationRange() {
        assertFinds("addr " + "fe80" + "::" + hex(4) + " end", "IPv6");
        assertThat(problems("addr ::1 end")).isEmpty();
        assertThat(problems("addr 2001:db8::7 end")).isEmpty();
        assertThat(problems("a ? b : c and Foo::bar")).isEmpty();
    }

    @Test
    void anIpv6AddressIsARunOfGroupsOfUpToFourHexDigitsWithTwoColonsAndNothingAlphanumericOrDottedBesideIt() {
        String loopback = "::" + "1";
        assertFinds("(" + "fe80" + "::" + "1" + ")", "IPv6");
        assertFinds("[" + "1234" + "::" + "1" + "]", "IPv6");
        assertFinds("a=" + "::" + "2" + ";", "IPv6");
        assertFinds("0:".repeat(7) + "9", "IPv6");
        assertThat(problems("(" + loopback + ")")).isEmpty();
        assertThat(problems("2001:DB8::" + "1 2001:db8:" + ":2")).isEmpty();
        assertThat(problems("fe80" + "::" + "1.")).as("a dot beside it").isEmpty();
        assertThat(problems(".fe80" + "::" + "1")).as("a dot before it").isEmpty();
        assertThat(problems("g" + "fe80" + "::" + "1")).as("a letter before it").isEmpty();
        assertThat(problems("fe80" + "::" + "1g")).as("a letter after it").isEmpty();
        assertThat(problems("12345" + "::" + "1")).as("a group of five digits").isEmpty();
        assertThat(problems("12:34 a:b a :: b ::: Foo::bar")).as("one colon, no digits or letters around").isEmpty();
    }

    @Test
    void aLongRunOfGroupsOrColonsIsScannedInLinearTimeAndWithoutOverflowingTheStack() {
        String colons = ":".repeat(20_000);
        String endedByALetter = "a:".repeat(10_000) + "g";
        String endedByADot = "1234:".repeat(4_000) + ".";
        String longAddress = "1234:".repeat(4_000) + "1234";
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(colons))).isEmpty();
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(endedByALetter))).isEmpty();
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(endedByADot))).isEmpty();
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(longAddress))).hasSize(1);
    }

    @Test
    void findsAUrlWhoseHostIsNotADocumentationHost() {
        assertFinds("http://" + hex(6) + ".example.net/stream", "URL");
        assertFinds("x-rincon-mp3radio://" + hex(6) + ".test/live", "URL");
        assertThat(problems("http://example.com/a https://stream.example.org:8443/x http://radio.invalid/")).isEmpty();
        assertThat(problems("http://192.0.2.1:1400/xml/device_description.xml")).isEmpty();
        assertThat(problems("file:///jffs/settings/queues#3 http:// ")).isEmpty();
        assertThat(problems("http://user:pass@example.com/x")).isEmpty();
    }

    @Test
    void acceptsTheXmlNamespaceIdentifiersTheProtocolsUse() {
        assertThat(problems("xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
            + "xmlns:xi=\"http://www.w3.org/2001/XInclude\" xmlns=\"urn:schemas-upnp-org:device-1-0\"")).isEmpty();
    }

    @Test
    void findsAnEmailOutsideTheDocumentationDomains() {
        assertFinds("owner@" + hex(6) + ".net", "email");
        assertThat(problems("a@example.com b@example.org c@x.invalid")).isEmpty();
    }

    @Test
    void aUrlSchemeStartsAtItsFirstLetterAndAUrlInsideAnotherUrlIsFound() {
        assertFinds("see 1http://" + hex(6) + ".net/x", "http://");
        assertFinds("://a://" + hex(6) + ".net", "a://");
        assertFinds("x:// then ftp://" + hex(6) + ".net/y", "ftp://");
        assertThat(problems("1://a.example.com a+b.c-d://x.example.org/p \"://\" ://")).isEmpty();
        assertThat(problems("http://schemas.xmlsoap.org/soap/envelope/ http://www.w3.org/2001/XInclude")).isEmpty();
    }

    @Test
    void anEmailIsReadUpToItsLastDomainLabelAndLongRunsWithoutAnAtSignAreScannedQuickly() {
        String label = hex(6);
        assertFinds("owner@mail." + label + ".net.", "owner@mail." + label + ".net");
        assertThat(problems("a@b.example.com. and a@" + "example.org-x")).hasSize(1);
        String run = "a.".repeat(5_000);
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(run + "-" + run))).isEmpty();
    }

    @Test
    void anEmailNeedsALocalPartRunAnAtSignAndADomainWithADotAndAFailedDomainLetsTheNextRunStartOne() {
        String host = hex(6);
        assertFinds("<" + "o_w+n%e.r-1@" + host + ".net>", "o_w+n%e.r-1@" + host + ".net");
        assertFinds("x@y@" + host + ".net", "y@" + host + ".net");
        assertThat(problems("x@y@" + host + ".net")).as("only the second run is an address").hasSize(1);
        assertFinds("a@" + host + "-1.b-2.net", "a@" + host + "-1.b-2.net");
        assertThat(problems("a@b a@ a@.net a@b..net @example.com a@-")).as("no dotted domain").isEmpty();
        assertThat(problems("A@EXAMPLE.COM a@Example.Org b@c.invalid")).as("documentation hosts").isEmpty();
        assertThat(problems("a@b.example.com@" + host + ".net")).as("the domain's run is not a local part").isEmpty();
    }

    @Test
    void longRunsWithoutADomainAreScannedInOnePass() {
        String noAtSign = "a".repeat(20_000);
        String atSigns = "a@".repeat(10_000);
        String dotted = "a@a.".repeat(5_000);
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(noAtSign))).isEmpty();
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(atSigns))).isEmpty();
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(dotted))).isNotEmpty();
    }

    @Test
    void aMusicServiceIdIsZerosAfterAnyLetterGroupsEndedByAColonOrEncodedColon() {
        String spotify = "spoti" + "fy:";
        assertThat(problems(spotify + "0 " + spotify + "track:00 " + spotify + "a%3ab:0.mp3 " + spotify + "0.a1"))
            .isEmpty();
        assertFinds(spotify + "01", "music-service id");
        assertFinds(spotify + "0.", "music-service id");
        assertFinds(spotify + "0.-", "music-service id");
        assertFinds(spotify + "ab0", "music-service id");
        assertFinds(spotify + "a:", "music-service id");
        assertFinds(spotify + "a%3A0", "music-service id");
        assertFinds(spotify + "1:0", "music-service id");
        String groups = spotify + "a:".repeat(20_000) + "0";
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND, () -> problems(groups))).isEmpty();
    }

    @Test
    void aPlaceholderItemIsAKindANumberAndOptionallyASpaceAndPunctuationOrEntities() {
        for (String name : List.of("Track 7", "Album 3 & < > ] \" ' ", "Artist 2 &amp;&lt;&gt;&quot;&apos;",
            "Favourite 19 &amp; &lt; ]&gt;", "Track 1 ")) {
            assertThat(problems(element("dc:title", name))).as(name).isEmpty();
        }
        for (String name : List.of("Track", "Track x", "Track 1x", "Track 1 &am", "Track 1  x", "Track 1 &amp",
            "Tracks 1", "track 1", "Track  1")) {
            assertFinds(element("dc:title", name), "placeholder list");
        }
        String punctuation = "Track 1 " + "&".repeat(20_000);
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND,
            () -> problems(element("dc:title", punctuation)))).isEmpty();
    }

    @Test
    void findsAnSnOtherThanOne() {
        assertFinds("?sid=204&flags=8300&sn=" + (2 + random.nextInt(7)), "sn=");
        assertThat(problems("?sid=204&flags=8300&sn=1")).isEmpty();
    }

    @Test
    void findsAServiceTokenWhoseAccountPartIsNotZero() {
        assertFinds("SA_" + "RINCON52231_X_#Svc52231-" + hex(8) + "-Token", "token");
        assertThat(problems("SA_RINCON52231_X_#Svc52231-0-Token")).isEmpty();
        assertFinds("SA_" + "RINCON65031_" + hex(8), "descriptor");
        assertThat(problems("<desc>SA_RINCON65031_</desc>")).isEmpty();
    }

    @Test
    void findsAMusicServiceIdThatIsNotAllZeros() {
        assertFinds("x-sonos-" + "http:track%3a" + hex(10) + ".mp3?sid=204", "music-service id");
        assertFinds("spoti" + "fy:playlist:" + hex(10), "music-service id");
        assertThat(problems("x-sonos-" + "http:track%3a0000000000.mp3?sid=204 spoti" + "fy:track:0000")).isEmpty();
    }

    @Test
    void findsANameThatIsNotOnThePlaceholderList() {
        assertFinds("ZoneName='" + hex(5) + "'", "name");
        assertFinds(element("roomName", hex(5)), "name");
        assertFinds(element("friendlyName", hex(5)), "name");
        assertFinds(element("displayName", hex(5)), "name");
        assertFinds(element("dc:title", hex(5)), "name");
        assertFinds(element("dc:creator", hex(5)), "name");
        assertFinds(element("upnp:album", hex(5)), "name");
        assertFinds(element("r:streamContent", "Artist 1 - " + hex(5)), "name");
    }

    @Test
    void findsANameInsideEscapedLayers() {
        String inner = element("dc:title", hex(5));
        String once = inner.replace("<", "&lt;").replace(">", "&gt;");
        String twice = once.replace("&", "&amp;");

        assertFinds(once, "name");
        assertFinds(twice, "name");
    }

    @Test
    void acceptsEveryPlaceholderName() {
        String names = "ZoneName='Lounge' ZoneName='Kitchen' ZoneName='Office' ZoneName='Bed 1' ZoneName='Bed 2' "
            + "ZoneName='Guest Room' ZoneName='Den' <dc:title>Favourite 19 &amp; &lt; ]]&gt;</dc:title> "
            + "<dc:title>Track 3</dc:title><dc:creator>Artist 2</dc:creator><upnp:album>Album 9</upnp:album>"
            + "<r:streamContent>Artist 1 - Track 1</r:streamContent><r:streamContent>ZPSTR_CONNECTING</r:streamContent>"
            + "<roomName>Lounge</roomName><friendlyName>Den</friendlyName>";

        assertThat(problems(names)).isEmpty();
    }

    @Test
    void anEmptyNameIsNotAProblem() {
        assertThat(problems("<dc:title></dc:title>")).isEmpty();
    }

    /** The pattern the walk replaced, kept here only as the oracle the walk is compared with. */
    private static final Pattern IPV4_ORACLE = Pattern.compile(
        "(?<![0-9.])(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})(?![0-9.])");

    private static List<String> oracleIpv4(String text) {
        List<String> found = new ArrayList<>();
        Matcher matcher = IPV4_ORACLE.matcher(text);
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        return found;
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "192.0.2.1",
        "192.0.2.1 and more",
        "text 198.51.100.7",
        "ip=192.0.2.1\"",
        "<a>203.0.113.9</a>",
        "192.0.2.1 198.51.100.2",
        "192.0.2.1,198.51.100.2;203.0.113.3",
        ".192.0.2.1",
        "192.0.2.1.",
        "1192.0.2.1",
        "192.0.2.12345",
        "1234.0.2.1",
        "192.0.2.1234",
        "192.0.2.1.5",
        "1.2.3.4.5",
        "1.2.3",
        "1..2.3.4",
        "1.2.3.",
        "a192.0.2.1b",
        "127.0.0.1:8080",
        "1.2.3.4.5 192.0.2.1",
        "9.9.9.9.9.9 203.0.113.1 7.7.7.7.",
        "",
        "..."})
    void theIpv4WalkFindsExactlyWhatTheOldPatternFound(String text) {
        assertThat(Ipv4Addresses.in(text)).as(text).isEqualTo(oracleIpv4(text));
    }

    @Test
    void theIpv4WalkFindsAnAddressWhereverItSits() {
        assertThat(Ipv4Addresses.in("192.0.2.1")).containsExactly("192.0.2.1");
        assertThat(Ipv4Addresses.in("ip=192.0.2.1\"")).containsExactly("192.0.2.1");
        assertThat(Ipv4Addresses.in("192.0.2.1 198.51.100.2"))
            .containsExactly("192.0.2.1", "198.51.100.2");
        assertThat(Ipv4Addresses.in("1.2.3.4.5")).isEmpty();
        assertThat(Ipv4Addresses.in("1234.0.2.1")).isEmpty();
        assertThat(Ipv4Addresses.in("192.0.2.1.")).isEmpty();
        assertThat(Ipv4Addresses.in(".192.0.2.1")).isEmpty();
        assertThat(Ipv4Addresses.in("1192.0.2.1")).isEmpty();
    }

    @Test
    void aLongRunOfDottedDigitsIsScannedInLinearTime() {
        String dotted = "1.".repeat(50_000) + "1";
        String spaced = "192.0.2.1 ".repeat(20_000);
        String longRuns = "1.".repeat(10_000) + "192.0.2.1";
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND,
            () -> Ipv4Addresses.in(dotted))).isEmpty();
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND,
            () -> Ipv4Addresses.in(spaced))).hasSize(20_000);
        assertThat(assertTimeoutPreemptively(LINEAR_TIME_BOUND,
            () -> Ipv4Addresses.in(longRuns))).isEmpty();
        assertThat(Ipv4Addresses.in(dotted)).isEqualTo(oracleIpv4(dotted.substring(0, 200)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "printer.local", "[::1]", "2130706433", "0x7f.0x1"})
    void theFiveHostsOfTheOutsideArtRefusalTestsAreAcceptedInATestButNotInAFixtureFile(String host) {
        String url = "https://" + host + "/a";

        assertThat(SonosFixtureScanner.problems(url, false)).isEmpty();
        assertThat(SonosFixtureScanner.problems(url, true)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"printer.lan", "0x7f.0x2", "2130706434", "localhost.net", "xlocalhost",
        "printer.local.net", "LOCALHOST"})
    void aNearMissOfTheFiveHostsIsStillFound(String host) {
        assertFinds("https://" + host + "/a", "URL");
    }
}
