package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.Test;

/** The checks an SSDP reply and an mDNS packet share, named by the first part of the location that fails. */
class LocationRulesTest {

    private static final InetAddress SOURCE = Ip.doc(10);
    private static final SpeakerEndpointPolicy PORT_1400 = address -> address.getPort() == 1400;
    private static final String GOOD = "http://192.0.2.10:1400/xml/device_description.xml";

    private static LocationRules.Located locate(String value) {
        return LocationRules.locate(value, SOURCE, PORT_1400);
    }

    private static void assertFails(String value, LocationRules.Failure failure) {
        LocationRules.Located located = locate(value);
        assertThat(located.address()).isNull();
        assertThat(located.failed()).isEqualTo(failure);
    }

    @Test
    void aWellFormedLocationOfTheSourceGivesItsAddress() {
        LocationRules.Located located = locate(GOOD);

        assertThat(located.address()).isEqualTo(new InetSocketAddress(SOURCE, 1400));
        assertThat(located.failed()).isNull();
    }

    @Test
    void aMissingOrEmptyLocationIsMissing() {
        assertFails(null, LocationRules.Failure.LOCATION_MISSING);
        assertFails("", LocationRules.Failure.LOCATION_MISSING);
    }

    @Test
    void theSchemeMustBeExactlyLowerCaseHttp() {
        assertFails("HTTP://192.0.2.10:1400/xml/device_description.xml", LocationRules.Failure.LOCATION_SCHEME);
        assertFails("https://192.0.2.10:1400/xml/device_description.xml", LocationRules.Failure.LOCATION_SCHEME);
        assertFails("192.0.2.10:1400/xml/device_description.xml", LocationRules.Failure.LOCATION_SCHEME);
    }

    @Test
    void theHostMustBeADottedQuad() {
        assertFails("http://speaker.example.com:1400/xml/device_description.xml", LocationRules.Failure.LOCATION_HOST);
        assertFails("http://192.0.2.1.1:1400/xml/device_description.xml", LocationRules.Failure.LOCATION_HOST);
        assertFails("http://:1400/xml/device_description.xml", LocationRules.Failure.LOCATION_HOST);
        assertFails("http://192.0.2.10", LocationRules.Failure.LOCATION_PORT_FORM);
    }

    @Test
    void thePortMustBeOneToFiveDigits() {
        assertFails("http://192.0.2.10/xml/device_description.xml", LocationRules.Failure.LOCATION_PORT_FORM);
        assertFails("http://192.0.2.10:/xml/device_description.xml", LocationRules.Failure.LOCATION_PORT_FORM);
        assertFails("http://192.0.2.10:140a/xml/device_description.xml", LocationRules.Failure.LOCATION_PORT_FORM);
        assertFails("http://192.0.2.10:123456/xml/device_description.xml", LocationRules.Failure.LOCATION_PORT_FORM);
    }

    @Test
    void thePathMustBeExactlyTheDeviceDescription() {
        assertFails("http://192.0.2.10:1400/", LocationRules.Failure.LOCATION_PATH);
        assertFails("http://192.0.2.10:1400/xml/device_description.xml?x=1", LocationRules.Failure.LOCATION_PATH);
        assertFails("http://192.0.2.10:1400/xml/device_description.xml#a", LocationRules.Failure.LOCATION_PATH);
        assertFails("http://192.0.2.10:1400?a=/xml/device_description.xml", LocationRules.Failure.LOCATION_PATH);
        assertFails("http://192.0.2.10:1400#a/xml/device_description.xml", LocationRules.Failure.LOCATION_PATH);
        assertFails("http://192.0.2.10:1400/xml/device_description.xml/", LocationRules.Failure.LOCATION_PATH);
    }

    @Test
    void theHostMustBeTheSourceOfThePacket() {
        assertFails("http://192.0.2.11:1400/xml/device_description.xml", LocationRules.Failure.SOURCE);
    }

    @Test
    void thePortMustBeAtMostSixtyFiveThousandFiveHundredAndThirtyFive() {
        SpeakerEndpointPolicy anything = address -> true;

        assertThat(LocationRules.locate("http://192.0.2.10:65535/xml/device_description.xml", SOURCE, anything)
            .address()).isEqualTo(new InetSocketAddress(SOURCE, 65_535));
        assertThat(LocationRules.locate("http://192.0.2.10:65536/xml/device_description.xml", SOURCE, anything)
            .failed()).isEqualTo(LocationRules.Failure.PORT);
        assertThat(LocationRules.locate("http://192.0.2.10:99999/xml/device_description.xml", SOURCE, anything)
            .failed()).isEqualTo(LocationRules.Failure.PORT);
    }

    @Test
    void thePolicyHasTheLastWord() {
        assertFails("http://192.0.2.10:1401/xml/device_description.xml", LocationRules.Failure.ENDPOINT);
    }

    @Test
    void aHouseholdIsOneToSixtyFourOfLettersDigitsUnderscoreDotAndHyphen() {
        assertThat(LocationRules.validHousehold(FakeIds.HOUSEHOLD_1 + ".x-y")).isTrue();
        assertThat(LocationRules.validHousehold("a")).isTrue();
        assertThat(LocationRules.validHousehold("a".repeat(64))).isTrue();
        assertThat(LocationRules.validHousehold("a".repeat(65))).isFalse();
        assertThat(LocationRules.validHousehold("")).isFalse();
        assertThat(LocationRules.validHousehold("a b")).isFalse();
        assertThat(LocationRules.validHousehold("a/b")).isFalse();
        assertThat(LocationRules.validHousehold(null)).isFalse();
    }

    @Test
    void whatTheResultPrintsHoldsNoAddress() {
        assertThat(locate(GOOD).toString()).isEqualTo("Located[accepted]");
        assertThat(locate("").toString()).isEqualTo("Located[LOCATION_MISSING]");
    }
}
