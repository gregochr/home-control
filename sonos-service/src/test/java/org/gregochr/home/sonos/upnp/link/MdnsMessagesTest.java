package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.CACHE_FLUSH;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.CLASS_IN;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.LOCATION;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.ROOM;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TTL;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_A;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_PTR;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_SRV;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_TXT;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.address;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.cat;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.instance;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.name;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.service;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.srv;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.txt;

import java.nio.charset.StandardCharsets;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.junit.jupiter.api.Test;

/** What a Sonos mDNS response must hold to be read: the instance, and the three TXT keys of that instance. */
class MdnsMessagesTest {

    private static final String PLAYER = FakeIds.PLAYER_1;
    private static final String HOUSEHOLD = FakeIds.HOUSEHOLD_1;
    private static final byte[] HOST = name("Sonos-FAKEHOST", "local");

    private static MdnsMessages.Service parsed(byte[] packet) {
        MdnsMessages.Outcome outcome = MdnsMessages.parse(packet);
        assertThat(outcome).isInstanceOf(MdnsMessages.Outcome.Parsed.class);
        return ((MdnsMessages.Outcome.Parsed) outcome).service();
    }

    private static MdnsRejection rejection(byte[] packet) {
        MdnsMessages.Outcome outcome = MdnsMessages.parse(packet);
        assertThat(outcome).isInstanceOf(MdnsMessages.Outcome.Rejected.class);
        return ((MdnsMessages.Outcome.Rejected) outcome).reason();
    }

    private static MdnsPacketBuilder withPtr() {
        return MdnsPacketBuilder.response().answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM));
    }

    private static MdnsPacketBuilder withInstanceTxt(MdnsPacketBuilder builder, String... strings) {
        return builder.additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN | CACHE_FLUSH, TTL, txt(strings));
    }

    private static String[] keys(String location, String household, String uuid) {
        return new String[] {"location=" + location, "hhid=" + household, "uuid=" + uuid};
    }

    @Test
    void aSpeakersResponseGivesItsInstanceLocationHouseholdAndUuid() {
        MdnsMessages.Service read = parsed(MdnsPacketBuilder.speaker());

        assertThat(read.instance()).isEqualTo(PLAYER + "@" + ROOM);
        assertThat(read.location()).isEqualTo(LOCATION);
        assertThat(read.household()).isEqualTo(HOUSEHOLD);
        assertThat(read.uuid()).isEqualTo(PLAYER);
    }

    @Test
    void theSameAnnouncementWithEveryNameAfterTheFirstCompressedIsRead() {
        MdnsMessages.Service read = parsed(MdnsPacketBuilder.compressedSpeaker(PLAYER, HOUSEHOLD, LOCATION));

        assertThat(read.instance()).isEqualTo(PLAYER + "@" + ROOM);
        assertThat(read.location()).isEqualTo(LOCATION);
    }

    @Test
    void theTxtRecordMayComeBeforeOrAfterTheSrvAndARecords() {
        byte[] txtFirst = withInstanceTxt(withPtr(), keys(LOCATION, HOUSEHOLD, PLAYER))
            .additional(instance(PLAYER, ROOM), TYPE_SRV, CLASS_IN, TTL, srv(1400, HOST))
            .additional(HOST, TYPE_A, CLASS_IN, TTL, address(192, 0, 2, 10)).build();
        byte[] txtLast = withPtr().additional(HOST, TYPE_A, CLASS_IN, TTL, address(192, 0, 2, 10))
            .additional(instance(PLAYER, ROOM), TYPE_SRV, CLASS_IN, TTL, srv(1400, HOST))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL, txt(keys(LOCATION, HOUSEHOLD, PLAYER)))
            .build();

        assertThat(parsed(txtFirst)).isEqualTo(parsed(txtLast));
    }

    @Test
    void theServiceNameAndTheKeysMatchWhateverTheirAsciiCase() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(name("_SONOS", "_Tcp", "LOCAL"), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(name(PLAYER + "@" + ROOM, "_sonos", "_TCP", "local"), TYPE_TXT, CLASS_IN, TTL,
                txt("LOCATION=" + LOCATION, "HHid=" + HOUSEHOLD, "UUID=" + PLAYER)).build();

        MdnsMessages.Service read = parsed(packet);

        assertThat(read.location()).isEqualTo(LOCATION);
        assertThat(read.household()).isEqualTo(HOUSEHOLD);
        assertThat(read.uuid()).isEqualTo(PLAYER);
    }

    @Test
    void anInstanceLabelThatHoldsADotIsOneLabelNotTwo() {
        String room = "Living.Room";
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, room))
            .additional(instance(PLAYER, room), TYPE_TXT, CLASS_IN, TTL, txt(keys(LOCATION, HOUSEHOLD, PLAYER)))
            .build();

        assertThat(parsed(packet).instance()).isEqualTo(PLAYER + "@Living.Room");
    }

    @Test
    void theSameInstanceNamedTwiceIsStillOneInstance() {
        byte[] packet = withInstanceTxt(withPtr()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM)), keys(LOCATION, HOUSEHOLD, PLAYER))
            .build();

        assertThat(parsed(packet).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void aQuestionSectionIsSkippedWithoutBeingRead() {
        byte[] packet = MdnsPacketBuilder.response().question(service(), TYPE_PTR, CLASS_IN)
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL, txt(keys(LOCATION, HOUSEHOLD, PLAYER)))
            .build();

        assertThat(parsed(packet).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void aQuestionThatRunsPastTheEndIsMalformed() {
        byte[] packet = MdnsPacketBuilder.response().raw(name("_sonos", "_tcp", "local")).buildWithCounts(1, 0, 0, 0);

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aTxtValueMayHoldEqualsSignsAndAKeyWithoutOneIsAnEmptyValue() {
        byte[] packet = withInstanceTxt(withPtr(), "location=" + LOCATION + "?a=b", "hhid=" + HOUSEHOLD,
            "uuid=" + PLAYER, "flag").build();

        assertThat(parsed(packet).location()).isEqualTo(LOCATION + "?a=b");
    }

    @Test
    void aKeyWithNoEqualsSignThatIsOneOfTheThreeHasAnEmptyValue() {
        byte[] packet = withInstanceTxt(withPtr(), "location", "hhid=" + HOUSEHOLD, "uuid=" + PLAYER).build();

        assertThat(parsed(packet).location()).isEmpty();
    }

    @Test
    void aRepeatOfAnOtherKeyIsNotAnError() {
        byte[] packet = withInstanceTxt(withPtr(), "bootseq=1", "bootseq=2", "location=" + LOCATION,
            "hhid=" + HOUSEHOLD, "uuid=" + PLAYER).build();

        assertThat(parsed(packet).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void aRepeatedKeyInOneTxtRecordIsMalformed() {
        byte[] packet = withInstanceTxt(withPtr(), "location=" + LOCATION, "hhid=" + HOUSEHOLD, "uuid=" + PLAYER,
            "LOCATION=" + LOCATION).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aKeyRepeatedInASecondTxtRecordOfTheInstanceIsMalformed() {
        byte[] packet = withInstanceTxt(withInstanceTxt(withPtr(), keys(LOCATION, HOUSEHOLD, PLAYER)),
            "hhid=" + HOUSEHOLD).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void keysSplitAcrossTwoTxtRecordsOfTheInstanceAreMerged() {
        byte[] packet = withInstanceTxt(withInstanceTxt(withPtr(), "location=" + LOCATION, "hhid=" + HOUSEHOLD),
            "uuid=" + PLAYER).build();

        assertThat(parsed(packet).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void aKeyIsMatchedOnAsciiCaseOnlyNotOnWhatUnicodeFoldsToAscii() {
        byte[] dotlessI = "locatıon=".concat(LOCATION).getBytes(StandardCharsets.UTF_8);
        byte[] dotlessHousehold = "hhıd=".concat(HOUSEHOLD).getBytes(StandardCharsets.UTF_8);
        byte[] uuid = ("uuid=" + PLAYER).getBytes(StandardCharsets.US_ASCII);
        byte[] hhid = ("hhid=" + HOUSEHOLD).getBytes(StandardCharsets.US_ASCII);
        byte[] location = ("location=" + LOCATION).getBytes(StandardCharsets.US_ASCII);

        byte[] noLocation = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL,
                MdnsPacketBuilder.txtBytes(dotlessI, hhid, uuid)).build();
        byte[] noHousehold = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL,
                MdnsPacketBuilder.txtBytes(location, dotlessHousehold, uuid)).build();

        assertThat(rejection(noLocation)).isEqualTo(MdnsRejection.LOCATION_MISSING);
        assertThat(rejection(noHousehold)).isEqualTo(MdnsRejection.HOUSEHOLD);
    }

    @Test
    void aMissingKeyIsNamedByTheCheckItWouldHaveFailed() {
        assertThat(rejection(withInstanceTxt(withPtr(), "hhid=" + HOUSEHOLD, "uuid=" + PLAYER).build()))
            .isEqualTo(MdnsRejection.LOCATION_MISSING);
        assertThat(rejection(withInstanceTxt(withPtr(), "location=" + LOCATION, "uuid=" + PLAYER).build()))
            .isEqualTo(MdnsRejection.HOUSEHOLD);
        assertThat(rejection(withInstanceTxt(withPtr(), "location=" + LOCATION, "hhid=" + HOUSEHOLD).build()))
            .isEqualTo(MdnsRejection.ID);
    }

    @Test
    void aPtrWithNoTxtInThePacketIsIncomplete() {
        assertThat(rejection(withPtr().build())).isEqualTo(MdnsRejection.INCOMPLETE);
    }

    @Test
    void aTxtThatBelongsToAnotherInstanceDoesNotCompleteThePtr() {
        byte[] packet = withPtr().additional(instance(FakeIds.PLAYER_2, ROOM), TYPE_TXT, CLASS_IN, TTL,
            txt(keys(LOCATION, HOUSEHOLD, FakeIds.PLAYER_2))).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.INCOMPLETE);
    }

    @Test
    void aTxtWithNoPtrIsIncomplete() {
        byte[] packet = withInstanceTxt(MdnsPacketBuilder.response(), keys(LOCATION, HOUSEHOLD, PLAYER)).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.INCOMPLETE);
    }

    @Test
    void aPacketThatNamesNoServiceAtAllIsIncomplete() {
        assertThat(rejection(MdnsPacketBuilder.response().build())).isEqualTo(MdnsRejection.INCOMPLETE);
    }

    @Test
    void aPtrOfAnotherServiceOrOfNoInstanceNameIsNotAnInstance() {
        byte[] otherService = MdnsPacketBuilder.response()
            .answer(name("_airplay", "_tcp", "local"), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM)).build();
        byte[] notAnInstance = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, name("_sonos", "_tcp", "local")).build();
        byte[] otherSuffix = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, name(PLAYER + "@" + ROOM, "_sonos", "_udp", "local")).build();
        byte[] tooDeep = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, name("a", PLAYER + "@" + ROOM, "_sonos", "_tcp", "local"))
            .build();

        assertThat(rejection(otherService)).isEqualTo(MdnsRejection.INCOMPLETE);
        assertThat(rejection(notAnInstance)).isEqualTo(MdnsRejection.INCOMPLETE);
        assertThat(rejection(otherSuffix)).isEqualTo(MdnsRejection.INCOMPLETE);
        assertThat(rejection(tooDeep)).isEqualTo(MdnsRejection.INCOMPLETE);
    }

    @Test
    void twoInstancesInOnePacketAreMultiple() {
        byte[] packet = withInstanceTxt(
            withPtr().answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(FakeIds.PLAYER_2, ROOM)),
            keys(LOCATION, HOUSEHOLD, PLAYER))
            .additional(instance(FakeIds.PLAYER_2, ROOM), TYPE_TXT, CLASS_IN, TTL,
                txt(keys(LOCATION, HOUSEHOLD, FakeIds.PLAYER_2))).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MULTIPLE);
    }

    @Test
    void aGoodbyeRecordWithATimeToLiveOfZeroIsIgnored() {
        byte[] goodbyePtr = withInstanceTxt(MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, 0, instance(PLAYER, ROOM)), keys(LOCATION, HOUSEHOLD, PLAYER))
            .build();
        byte[] goodbyeTxt = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, 0, txt(keys(LOCATION, HOUSEHOLD, PLAYER)))
            .build();

        assertThat(rejection(goodbyePtr)).isEqualTo(MdnsRejection.INCOMPLETE);
        assertThat(rejection(goodbyeTxt)).isEqualTo(MdnsRejection.INCOMPLETE);
    }

    @Test
    void aGoodbyeWithAMalformedNameIsStillMalformed() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, 0, new byte[] {3, 'a'}).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aTimeToLiveWithTheHighBitSetIsStillLive() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, 0x80000000L, instance(PLAYER, ROOM))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, 0x80000000L,
                txt(keys(LOCATION, HOUSEHOLD, PLAYER))).build();

        assertThat(parsed(packet).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void aRecordOfAnUnknownTypeIsSkippedByItsLengthWhateverItsClass() {
        byte[] packet = withInstanceTxt(withPtr().additional(name("x"), 99, 3, TTL, new byte[] {1, 2, 3}),
            keys(LOCATION, HOUSEHOLD, PLAYER)).build();

        assertThat(parsed(packet).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void aTxtOfSomeOtherServiceIsSkippedWithoutBeingReadEvenIfItsStringsAreBroken() {
        byte[] packet = withInstanceTxt(withPtr().additional(name("printer", "_ipp", "_tcp", "local"), TYPE_TXT,
            CLASS_IN, TTL, new byte[] {50, 'x'}), keys(LOCATION, HOUSEHOLD, PLAYER)).build();

        assertThat(parsed(packet).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void aRecordLengthPastTheEndOfThePacketIsMalformed() {
        byte[] packet = withInstanceTxt(withPtr(), keys(LOCATION, HOUSEHOLD, PLAYER))
            .additionalWithLength(HOST, TYPE_A, 400, address(192, 0, 2, 10)).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void anSrvRecordUnderSevenBytesIsMalformedAndOneOfExactlySevenIsNot() {
        byte[] six = withInstanceTxt(withPtr(), keys(LOCATION, HOUSEHOLD, PLAYER))
            .additional(instance(PLAYER, ROOM), TYPE_SRV, CLASS_IN, TTL, new byte[6]).build();
        byte[] seven = withInstanceTxt(withPtr(), keys(LOCATION, HOUSEHOLD, PLAYER))
            .additional(instance(PLAYER, ROOM), TYPE_SRV, CLASS_IN, TTL, srv(1400, new byte[] {0})).build();

        assertThat(rejection(six)).isEqualTo(MdnsRejection.MALFORMED);
        assertThat(parsed(seven).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void anSrvTargetThatRunsPastItsDataIsMalformed() {
        byte[] packet = withInstanceTxt(withPtr(), keys(LOCATION, HOUSEHOLD, PLAYER))
            .additional(instance(PLAYER, ROOM), TYPE_SRV, CLASS_IN, TTL, cat(srv(1400, new byte[0]), new byte[] {9}))
            .build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void anARecordThatIsNotFourBytesIsMalformed() {
        for (int length : new int[] {0, 3, 5}) {
            byte[] packet = withInstanceTxt(withPtr(), keys(LOCATION, HOUSEHOLD, PLAYER))
                .additional(HOST, TYPE_A, CLASS_IN, TTL, new byte[length]).build();

            assertThat(rejection(packet)).as("length " + length).isEqualTo(MdnsRejection.MALFORMED);
        }
    }

    @Test
    void aReadRecordOfAnyClassButInIsMalformedWhateverItsCacheFlushBit() {
        for (int type : new int[] {TYPE_A, TYPE_PTR, TYPE_TXT, TYPE_SRV}) {
            byte[] data = type == TYPE_A ? address(192, 0, 2, 10) : type == TYPE_SRV ? srv(1400, new byte[] {0})
                : type == TYPE_TXT ? txt("a=b") : new byte[] {0};
            byte[] packet = MdnsPacketBuilder.response().additional(HOST, type, 3, TTL, data).build();
            byte[] flushed = MdnsPacketBuilder.response().additional(HOST, type, 3 | CACHE_FLUSH, TTL, data).build();

            assertThat(rejection(packet)).as("type " + type).isEqualTo(MdnsRejection.MALFORMED);
            assertThat(rejection(flushed)).as("flushed type " + type).isEqualTo(MdnsRejection.MALFORMED);
        }
    }

    @Test
    void aTxtStringThatRunsPastItsDataIsMalformed() {
        byte[] packet = withPtr().additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL, new byte[] {10, 'a'})
            .build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aTxtStringThatEndsExactlyAtItsDataIsRead() {
        byte[] packet = withInstanceTxt(withPtr(), keys(LOCATION, HOUSEHOLD, PLAYER)).build();

        assertThat(parsed(packet).uuid()).isEqualTo(PLAYER);
    }

    @Test
    void anEmptyTxtRecordHasNoKeys() {
        byte[] packet = withPtr().additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL, new byte[0]).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.LOCATION_MISSING);
    }

    @Test
    void whatTheOutcomesPrintHoldsNoPartOfThePacket() {
        MdnsMessages.Outcome parsed = MdnsMessages.parse(MdnsPacketBuilder.speaker());
        MdnsMessages.Outcome rejected = MdnsMessages.parse(new byte[3]);

        assertThat(parsed.toString()).isEqualTo("Parsed[]");
        assertThat(((MdnsMessages.Outcome.Parsed) parsed).service().toString()).isEqualTo("Service[]");
        assertThat(rejected.toString()).isEqualTo("Rejected[reason=MALFORMED]");
    }
}
