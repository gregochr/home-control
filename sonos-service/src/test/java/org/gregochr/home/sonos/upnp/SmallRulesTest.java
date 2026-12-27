package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** The small pure rules: faults, addresses, source kinds, transport states, actions and exchange results. */
class SmallRulesTest {

    private static InetAddress ip(int a, int b, int c, int d) throws UnknownHostException {
        return InetAddress.getByAddress(new byte[] {(byte) a, (byte) b, (byte) c, (byte) d});
    }

    @ParameterizedTest
    @CsvSource({"402,INVALID_ARGS", "701,NOT_AVAILABLE_NOW", "711,NOT_AVAILABLE_NOW", "712,NOT_AVAILABLE_NOW",
        "715,NOT_AVAILABLE_NOW", "714,UNPLAYABLE", "716,UNPLAYABLE", "737,UNPLAYABLE", "738,UNPLAYABLE",
        "739,UNPLAYABLE", "804,UNPLAYABLE", "803,OTHER", "805,OTHER", "800,NOT_COORDINATOR_OR_UNPLAYABLE", "401,OTHER",
        "501,OTHER", "713,OTHER", "736,OTHER", "740,OTHER", "799,OTHER", "801,OTHER", "0,OTHER"})
    void eachFaultCodeHasItsMeaning(int code, Refusal expected) {
        assertThat(UpnpFaults.refusal(code)).isEqualTo(expected);
    }

    static Stream<Arguments> blocked() throws UnknownHostException {
        return Stream.of(Arguments.of(ip(0, 0, 0, 0)), Arguments.of(ip(0, 255, 255, 255)),
            Arguments.of(ip(127, 0, 0, 1)), Arguments.of(ip(127, 255, 255, 255)), Arguments.of(ip(169, 254, 0, 1)),
            Arguments.of(ip(169, 254, 255, 255)), Arguments.of(ip(224, 0, 0, 1)), Arguments.of(ip(239, 255, 255, 255)),
            Arguments.of(ip(255, 255, 255, 255)), Arguments.of(InetAddress.getByName("::1")));
    }

    static Stream<Arguments> allowed() throws UnknownHostException {
        return Stream.of(Arguments.of(ip(1, 0, 0, 1)), Arguments.of(ip(126, 255, 255, 255)),
            Arguments.of(ip(128, 0, 0, 1)), Arguments.of(ip(169, 253, 1, 1)), Arguments.of(ip(169, 255, 1, 1)),
            Arguments.of(ip(168, 254, 1, 1)), Arguments.of(ip(223, 255, 255, 255)), Arguments.of(ip(240, 0, 0, 1)),
            Arguments.of(ip(255, 255, 255, 254)), Arguments.of(ip(255, 0, 0, 1)), Arguments.of(ip(10, 0, 0, 5)),
            Arguments.of(ip(192, 168, 1, 9)));
    }

    @ParameterizedTest
    @MethodSource("blocked")
    void aSpeakerNeverHasThisAddress(InetAddress address) {
        assertThat(AddressCheck.isAcceptable(address)).isFalse();
    }

    @ParameterizedTest
    @MethodSource("allowed")
    void aSpeakerMayHaveThisAddress(InetAddress address) {
        assertThat(AddressCheck.isAcceptable(address)).isTrue();
    }

    @Test
    void noAddressIsNotAnAcceptableAddress() {
        assertThat(AddressCheck.isAcceptable(null)).isFalse();
    }

    @Test
    void theProductionPolicyAcceptsOnlyPort1400OnAnAcceptableAddress() throws UnknownHostException {
        SpeakerEndpointPolicy policy = SpeakerEndpointPolicy.production();

        assertThat(SpeakerEndpointPolicy.SPEAKER_PORT).isEqualTo(1400);
        assertThat(policy.accepts(new InetSocketAddress(ip(192, 0, 2, 9), 1400))).isTrue();
        assertThat(policy.accepts(new InetSocketAddress(ip(192, 0, 2, 9), 1401))).isFalse();
        assertThat(policy.accepts(new InetSocketAddress(ip(192, 0, 2, 9), 1399))).isFalse();
        assertThat(policy.accepts(new InetSocketAddress(InetAddress.getLoopbackAddress(), 1400))).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"x-rincon-queue:abc,QUEUE", "x-sonosapi-stream:s0,RADIO", "x-sonosapi-radio:s0,RADIO",
        "x-sonosapi-hls:s0,RADIO", "x-rincon-mp3radio://stream.example.com/x,RADIO",
        "aac://stream.example.com/x,RADIO", "hls-radio://stream.example.com/x,RADIO",
        "x-sonos-htastream:abc:spdif,TV", "x-rincon-stream:abc,LINEIN", "x-sonos-vli:abc:airplay,AIRPLAY",
        "x-sonos-vli:abc:AirPlay2,AIRPLAY", "x-sonos-vli:abc:spotify,CONNECT", "x-rincon:abc,MEMBER",
        "http://stream.example.com/x,STREAM", "https://stream.example.com/x,STREAM",
        "ftp://stream.example.com/x,OTHER", "x-unknown:1,OTHER"})
    void eachSourceUriMeansItsKind(String uri, SourceKind expected) {
        assertThat(SourceKinds.of(uri)).isEqualTo(expected);
    }

    @Test
    void noUriMeansNoSource() {
        assertThat(SourceKinds.of(null)).isEqualTo(SourceKind.NONE);
        assertThat(SourceKinds.of("")).isEqualTo(SourceKind.NONE);
    }

    @ParameterizedTest
    @CsvSource({"PLAYING,PLAYING", "PAUSED_PLAYBACK,PAUSED", "STOPPED,STOPPED", "TRANSITIONING,TRANSITIONING",
        "NO_MEDIA_PRESENT,NO_MEDIA"})
    void eachTransportStateMapsToTheServicesWord(String name, TransportState expected) {
        assertThat(new TransportStates().map(name)).isEqualTo(expected);
    }

    @Test
    void anUnknownTransportStateIsStoppedAndLoggedOncePerValue() {
        TransportStates states = new TransportStates();
        try (LogCapture log = new LogCapture(TransportStates.class)) {
            assertThat(states.map("WEIRD")).isEqualTo(TransportState.STOPPED);
            assertThat(states.map("WEIRD")).isEqualTo(TransportState.STOPPED);
            assertThat(states.map("OTHER")).isEqualTo(TransportState.STOPPED);
            assertThat(states.map(null)).isEqualTo(TransportState.STOPPED);

            assertThat(log.messages()).containsExactly(
                "Unknown transport state WEIRD; treating it as STOPPED",
                "Unknown transport state OTHER; treating it as STOPPED",
                "Unknown transport state ; treating it as STOPPED");
        }
    }

    @Test
    void atMostSixteenDistinctUnknownStatesAreLogged() {
        TransportStates states = new TransportStates();
        try (LogCapture log = new LogCapture(TransportStates.class)) {
            for (int i = 0; i < 40; i++) {
                states.map("WEIRD" + i);
            }

            assertThat(log.messages()).hasSize(16);
        }
    }

    @Test
    void anUnknownStateIsCleanedBeforeItIsLogged() {
        try (LogCapture log = new LogCapture(TransportStates.class)) {
            new TransportStates().map("BAD\nLINE" + "x".repeat(100));

            assertThat(log.messages().get(0)).doesNotContain("\n").hasSizeLessThan(100);
        }
    }

    @Test
    void everyActionKnowsItsServiceNameStepAndHeader() {
        assertThat(Action.PLAY.soapActionHeader()).isEqualTo("\"urn:schemas-upnp-org:service:AVTransport:1#Play\"");
        assertThat(Action.GET_ZONE_GROUP_STATE.soapActionHeader())
            .isEqualTo("\"urn:schemas-upnp-org:service:ZoneGroupTopology:1#GetZoneGroupState\"");
        assertThat(Action.SET_VOLUME.service()).isEqualTo(Service.RENDERING_CONTROL);
        assertThat(Action.BROWSE.step()).isEqualTo(Step.BROWSE);
        assertThat(Action.GET_HOUSEHOLD_ID.soapName()).isEqualTo("GetHouseholdID");
    }

    @Test
    void onlyNextPreviousAndTheQueueChangesAreNotIdempotent() {
        List<Action> notIdempotent = java.util.Arrays.stream(Action.values()).filter(a -> !a.idempotent()).toList();

        assertThat(notIdempotent).containsExactlyInAnyOrder(Action.NEXT, Action.PREVIOUS,
            Action.ADD_URI_TO_QUEUE, Action.ADD_ITEM_TO_QUEUE, Action.REMOVE_TRACK_RANGE);
    }

    @Test
    void everyServiceHasItsControlPathAndUrn() {
        assertThat(Service.AV_TRANSPORT.controlPath()).isEqualTo("/MediaRenderer/AVTransport/Control");
        assertThat(Service.RENDERING_CONTROL.controlPath()).isEqualTo("/MediaRenderer/RenderingControl/Control");
        assertThat(Service.ZONE_GROUP_TOPOLOGY.controlPath()).isEqualTo("/ZoneGroupTopology/Control");
        assertThat(Service.CONTENT_DIRECTORY.controlPath()).isEqualTo("/MediaServer/ContentDirectory/Control");
        assertThat(Service.DEVICE_PROPERTIES.controlPath()).isEqualTo("/DeviceProperties/Control");
        assertThat(Service.DEVICE_PROPERTIES.urn()).isEqualTo("urn:schemas-upnp-org:service:DeviceProperties:1");
    }
}
