package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.CLASS_IN;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.ROOM;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TTL;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_PTR;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_TXT;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.instance;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.service;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.txt;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.junit.jupiter.api.Test;

/** Each way a packet can fail a check is counted under its own name, and nothing of the packet is kept. */
class MdnsSearchRejectionsTest {

    private static final String PLAYER = MdnsRig.player(10);
    private static final String HOUSEHOLD = FakeIds.HOUSEHOLD_1;
    private static final String GOOD = MdnsRig.location(MdnsRig.host(10), 1400);

    private final MdnsRig rig = new MdnsRig();

    /** A response for one instance with the given TXT strings. */
    private static byte[] withTxt(String player, String... strings) {
        return MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(player, ROOM))
            .additional(instance(player, ROOM), TYPE_TXT, CLASS_IN, TTL, txt(strings)).build();
    }

    private static byte[] withLocation(String location) {
        return withTxt(PLAYER, "location=" + location, "hhid=" + HOUSEHOLD, "uuid=" + PLAYER);
    }

    private Map<MdnsRejection, Integer> rejectedFrom(byte[] packet) {
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), packet);
        MdnsSearch.Round round = rig.search(3).search();
        assertThat(round.found()).isEmpty();
        assertThat(round.parsed()).isEqualTo(1);
        return round.rejected();
    }

    private void assertRejected(byte[] packet, MdnsRejection reason) {
        assertThat(rejectedFrom(packet)).containsOnly(Map.entry(reason, 1));
    }

    @Test
    void aPacketThatIsNotWellFormedIsMalformed() {
        assertRejected(MdnsPacketBuilder.response().raw(new byte[] {6, '_', 's', 'o', 'n', 'o', 's'})
            .buildWithCounts(0, 1, 0, 0), MdnsRejection.MALFORMED);
    }

    @Test
    void aTruncatedResponseIsTruncated() {
        assertRejected(MdnsPacketBuilder.with(MdnsRig.speaker(10), 2, 0x86), MdnsRejection.TRUNCATED);
    }

    @Test
    void aPtrWithNoTxtIsIncomplete() {
        assertRejected(MdnsPacketBuilder.response().answer(service(), TYPE_PTR, CLASS_IN, TTL,
            instance(PLAYER, ROOM)).build(), MdnsRejection.INCOMPLETE);
    }

    @Test
    void aLocationThatIsEmptyIsMissing() {
        assertRejected(withLocation(""), MdnsRejection.LOCATION_MISSING);
    }

    @Test
    void aLocationOverTheWrongSchemeIsRefused() {
        assertRejected(withLocation(GOOD.replace("http://", "https://")), MdnsRejection.LOCATION_SCHEME);
    }

    @Test
    void aLocationWhoseHostIsAnAddressOfNoSortIsRefused() {
        assertRejected(withLocation("http://speaker.example.com:1400/xml/device_description.xml"),
            MdnsRejection.LOCATION_HOST);
    }

    @Test
    void aLocationWithNoPortIsRefused() {
        assertRejected(withLocation("http://192.0.2.10/xml/device_description.xml"), MdnsRejection.LOCATION_PORT_FORM);
    }

    @Test
    void aLocationWithTheWrongPathIsRefused() {
        assertRejected(withLocation("http://192.0.2.10:1400/other.xml"), MdnsRejection.LOCATION_PATH);
    }

    @Test
    void aLocationThatNamesAnotherHostThanTheSourceIsRefused() {
        assertRejected(withLocation(MdnsRig.location(MdnsRig.host(11), 1400)), MdnsRejection.SOURCE);
    }

    @Test
    void aLocationWithAPortAboveSixtyFiveThousandIsRefused() {
        assertRejected(withLocation(MdnsRig.location(MdnsRig.host(10), 65_536)), MdnsRejection.PORT);
    }

    @Test
    void aLocationThePolicyRefusesIsRefusedAtTheEndpoint() {
        assertRejected(withLocation(MdnsRig.location(MdnsRig.host(10), 1500)), MdnsRejection.ENDPOINT);
    }

    @Test
    void aHouseholdOfTheWrongFormIsRefused() {
        assertRejected(withTxt(PLAYER, "location=" + GOOD, "hhid=bad id!", "uuid=" + PLAYER),
            MdnsRejection.HOUSEHOLD);
    }

    @Test
    void aUuidThatIsNotARinconPlayerIsRefused() {
        assertRejected(withTxt(PLAYER, "location=" + GOOD, "hhid=" + HOUSEHOLD, "uuid=NOT_A_PLAYER"),
            MdnsRejection.ID);
    }

    @Test
    void aUuidThatIsNotTheIdTheInstanceNameStartsWithIsRefused() {
        assertRejected(withTxt(PLAYER, "location=" + GOOD, "hhid=" + HOUSEHOLD, "uuid=" + MdnsRig.player(11)),
            MdnsRejection.ID);
    }

    @Test
    void anInstanceNameThatOnlyBeginsWithTheUuidWithNoAtSignAfterItIsRefused() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, MdnsPacketBuilder.name(PLAYER + "x", "_sonos", "_tcp", "local"))
            .additional(MdnsPacketBuilder.name(PLAYER + "x", "_sonos", "_tcp", "local"), TYPE_TXT, CLASS_IN, TTL,
                txt("location=" + GOOD, "hhid=" + HOUSEHOLD, "uuid=" + PLAYER)).build();

        assertRejected(packet, MdnsRejection.ID);
    }

    @Test
    void aPacketTheCheckThrowsOnIsUnreadableAndDoesNotEndTheRound() {
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), MdnsRig.speaker(10));
        rig.channel.packet(Duration.ofMillis(200), MdnsRig.source(11), MdnsRig.speaker(11));
        MdnsSearch search = new MdnsSearch(() -> rig.channel, rig.clock.ticker(), address -> {
            if (address.getAddress().equals(MdnsRig.host(10))) {
                throw new IllegalStateException("boom");
            }
            return true;
        }, 3, MdnsRig.INTERVAL, MdnsRig.WINDOW);

        MdnsSearch.Round round = search.search();

        assertThat(round.found()).containsExactly(MdnsRig.claim(11));
        assertThat(round.rejected()).containsOnly(Map.entry(MdnsRejection.UNREADABLE, 1));
    }

    @Test
    void anAcceptedClaimHoldsThePlayerHouseholdAndAddressOfItsPacket() {
        rig.speaks(10, 100);

        SsdpReplies.Found found = rig.search(3).search().found().get(0);

        assertThat(found.id()).isEqualTo(new PlayerId(PLAYER));
        assertThat(found.household()).isEqualTo(HOUSEHOLD);
        assertThat(found.address()).isEqualTo(new InetSocketAddress(Ip.doc(10), 1400));
    }

    @Test
    void theCountsOfSeveralKindsOfRejectionAreKeptApart() {
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), withLocation(""));
        rig.channel.packet(Duration.ofMillis(200), MdnsRig.source(10), withLocation(""));
        rig.channel.packet(Duration.ofMillis(300), MdnsRig.source(10), withLocation(GOOD.replace("http", "ftp")));

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.rejected()).containsOnly(Map.entry(MdnsRejection.LOCATION_MISSING, 2),
            Map.entry(MdnsRejection.LOCATION_SCHEME, 1));
        assertThat(round.dropped()).isEqualTo(3);
    }
}
