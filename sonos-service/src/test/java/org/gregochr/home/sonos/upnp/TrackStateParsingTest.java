package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The same track text means the same state on the event path and on the {@code positionInfo} path. */
class TrackStateParsingTest {

    private static final String DIDL_START = "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
        + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">";
    private static final String WITH_ITEM = DIDL_START + "<item id=\"-1\"><dc:title>Track 1</dc:title></item>"
        + "</DIDL-Lite>";
    private static final String NO_ITEM = DIDL_START + "</DIDL-Lite>";
    private static final TrackState TRACK = new TrackState.Present(new Track("Track 1", null, null));

    private CallsHarness harness;

    @BeforeEach
    void start() {
        harness = new CallsHarness();
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    static Stream<Arguments> texts() {
        return Stream.of(
            Arguments.of("valid", WITH_ITEM, TRACK),
            Arguments.of("leading spaces", "   " + WITH_ITEM, TRACK),
            Arguments.of("leading newline", "\n" + WITH_ITEM, TRACK),
            Arguments.of("leading tab and carriage return", "\t\r\n" + WITH_ITEM, TRACK),
            Arguments.of("BOM", "﻿" + WITH_ITEM, TRACK),
            Arguments.of("BOM then space", "﻿ " + WITH_ITEM, TRACK),
            Arguments.of("trailing whitespace", WITH_ITEM + " \n", TRACK),
            Arguments.of("empty", "", TrackState.CLEARED),
            Arguments.of("blank", "  \n ", TrackState.CLEARED),
            Arguments.of("BOM only", "﻿", TrackState.CLEARED),
            Arguments.of("not implemented", "NOT_IMPLEMENTED", TrackState.CLEARED),
            Arguments.of("not implemented with space", " NOT_IMPLEMENTED ", TrackState.CLEARED),
            Arguments.of("item-less DIDL", NO_ITEM, TrackState.CLEARED),
            Arguments.of("item-less DIDL with leading space", " " + NO_ITEM, TrackState.CLEARED),
            Arguments.of("garbage", "this is not metadata", TrackState.ABSENT),
            Arguments.of("truncated DIDL", " <DIDL-Lite", TrackState.ABSENT),
            Arguments.of("other document", " <other/>", TrackState.ABSENT));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("texts")
    void theEventPathClassifiesTheText(String label, String text, TrackState expected) throws Exception {
        LastChangeParser parser = new LastChangeParser(new TransportStates());

        assertThat(parser.parse("<Event><InstanceID val=\"0\"><CurrentTrackMetaData val=\""
            + SoapAnswers.attribute(text) + "\"/></InstanceID></Event>").track()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("texts")
    void thePositionInfoPathClassifiesTheText(String label, String text, TrackState expected) {
        harness.speaker().answer("GetPositionInfo", SoapAnswers.response("GetPositionInfo", "AVTransport",
            "<TrackURI>aac://stream.example.com/a</TrackURI><TrackMetaData>" + SoapAnswers.escape(text)
            + "</TrackMetaData>"));

        CallResult<org.gregochr.home.sonos.device.PlayerReport> result = harness.calls()
            .positionInfo(CallsHarness.PLAYER, harness.later());

        assertThat(result).isInstanceOf(CallResult.Ok.class);
        assertThat(((CallResult.Ok<org.gregochr.home.sonos.device.PlayerReport>) result).value().track())
            .isEqualTo(expected);
    }
}
