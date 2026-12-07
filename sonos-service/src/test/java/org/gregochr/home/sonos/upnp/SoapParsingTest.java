package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import org.gregochr.home.sonos.testing.BrokenWriter;
import org.gregochr.home.sonos.testing.Fixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SoapParsingTest {

    private static final String ENVELOPE_START = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
        + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>";
    private static final String ENVELOPE_END = "</s:Body></s:Envelope>";

    private static Rejection rejection(String body, Action action) {
        return assertThrows(XmlRejectedException.class, () -> SoapResponseParser.parse(body, action)).rejection();
    }

    @Test
    void theEnvelopeForAnActionWithArgumentsIsExactlyWhatSpeakersExpect() {
        String envelope = SoapEnvelopeWriter.write(Action.SET_VOLUME,
            List.of(new SoapArg("InstanceID", "0"), new SoapArg("Channel", "Master"),
                new SoapArg("DesiredVolume", "30")));

        assertThat(envelope).isEqualTo(ENVELOPE_START
            + "<u:SetVolume xmlns:u=\"urn:schemas-upnp-org:service:RenderingControl:1\">"
            + "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>30</DesiredVolume></u:SetVolume>"
            + ENVELOPE_END);
    }

    @Test
    void aWritingFailureIsReportedAndNeverSwallowed() {
        assertThatThrownBy(() -> SoapEnvelopeWriter.write(Action.PLAY, List.of(), new BrokenWriter()))
            .isInstanceOf(IllegalStateException.class).hasMessage("The SOAP envelope could not be written")
            .hasCauseInstanceOf(javax.xml.stream.XMLStreamException.class);
    }

    @Test
    void anActionWithNoArgumentsHasAnEmptyBodyElement() {
        assertThat(SoapEnvelopeWriter.write(Action.GET_ZONE_GROUP_STATE, List.of())).isEqualTo(ENVELOPE_START
            + "<u:GetZoneGroupState xmlns:u=\"urn:schemas-upnp-org:service:ZoneGroupTopology:1\">"
            + "</u:GetZoneGroupState>" + ENVELOPE_END);
    }

    @Test
    void textIsEscapedExactlyOnceAndReadsBackAsItWasWritten() throws Exception {
        String hostile = "a & b < c > d \" e ' f ]]> g é中";

        String envelope = SoapEnvelopeWriter.write(Action.PLAY, List.of(new SoapArg("Speed", hostile)));

        assertThat(envelope).contains("<Speed>a &amp; b &lt; c &gt; d \" e ' f ]]&gt; g é中</Speed>")
            .doesNotContain("&amp;amp;");
        assertThat(SecureXml.parse(envelope).descend("Body", "Play", "Speed").orElseThrow().text())
            .isEqualTo(hostile);
    }

    @Test
    void carriageReturnsTabsAndLineFeedsSurviveTheRoundTrip() throws Exception {
        String value = "a\r\nb\rc\td\ne\ud83d\ude00";

        String envelope = SoapEnvelopeWriter.write(Action.PLAY, List.of(new SoapArg("Speed", value)));

        assertThat(envelope).contains("a&#13;\nb&#13;c\td\ne\ud83d\ude00");
        assertThat(SecureXml.parse(envelope).descend("Body", "Play", "Speed").orElseThrow().text()).isEqualTo(value);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0000", "\u0001", "\u000b", "\u000c", "\u001f", "\ufffe", "\uffff", "\ud800", "\udc00",
        "ok\ud83d"})
    void aCharacterXmlCannotCarryIsRefused(String value) {
        assertThatThrownBy(() -> new SoapArg("Speed", value)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("A SOAP argument holds a character XML 1.0 cannot carry");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\t", "\n", "\r", " ", "\ud7ff", "\ue000", "\ufffd", "\ud83d\ude00", ""})
    void theEdgesOfTheLegalRangesAreAccepted(String value) {
        assertThat(new SoapArg("Speed", value).value()).isEqualTo(value);
    }

    @Test
    void aResponseGivesItsArgumentsInOrderAndTheFirstOfARepeat() throws Exception {
        assertThat(SoapResponseParser.parse(Fixtures.text("soap/transport-info.xml"), Action.GET_TRANSPORT_INFO))
            .containsExactly(Map.entry("CurrentTransportState", "PLAYING"), Map.entry("CurrentTransportStatus", "OK"),
                Map.entry("CurrentSpeed", "1"));
        assertThat(SoapResponseParser.parse(ENVELOPE_START + "<u:PlayResponse xmlns:u=\"urn:x\"><A>1</A><A>2</A>"
            + "</u:PlayResponse>" + ENVELOPE_END, Action.PLAY)).containsExactly(Map.entry("A", "1"));
    }

    @Test
    void aResponseWithNoArgumentsIsAnEmptyMap() throws Exception {
        assertThat(SoapResponseParser.parse(Fixtures.text("soap/play-response.xml"), Action.PLAY)).isEmpty();
    }

    @Test
    void aResponseForAnotherActionOrWithNoBodyIsRejected() {
        assertThat(rejection(Fixtures.text("soap/unrelated-response.xml"), Action.GET_TRANSPORT_INFO))
            .isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
        assertThat(rejection("<s:Envelope xmlns:s=\"urn:x\"/>", Action.PLAY))
            .isEqualTo(Rejection.UNEXPECTED_STRUCTURE);
        assertThat(rejection(Fixtures.text("soap/malformed.xml"), Action.PLAY)).isEqualTo(Rejection.MALFORMED);
    }

    @ParameterizedTest
    @CsvSource({"402", "501", "701", "711", "712", "714", "715", "716", "737", "738", "739", "800"})
    void aFaultFixtureGivesItsCode(int code) throws Exception {
        assertThat(FaultParser.errorCode(Fixtures.text("soap/fault-" + code + ".xml"))).isEqualTo(OptionalInt.of(code));
    }

    @Test
    void aFaultWithNoUsableCodeHasNone() throws Exception {
        assertThat(FaultParser.errorCode(Fixtures.text("soap/fault-no-code.xml"))).isEmpty();
        assertThat(FaultParser.errorCode(Fixtures.text("soap/volume.xml"))).isEmpty();
        assertThat(FaultParser.errorCode(codeEnvelope("abc"))).isEmpty();
        assertThat(FaultParser.errorCode(codeEnvelope(""))).isEmpty();
        assertThat(FaultParser.errorCode(codeEnvelope(" 714 "))).isEqualTo(OptionalInt.of(714));
    }

    @Test
    void aFaultThatIsNotWellFormedIsRejected() {
        assertThat(assertThrows(XmlRejectedException.class,
            () -> FaultParser.errorCode(Fixtures.text("soap/malformed.xml"))).rejection())
            .isEqualTo(Rejection.MALFORMED);
    }

    private static String codeEnvelope(String code) {
        return ENVELOPE_START + "<s:Fault><detail><UPnPError><errorCode>" + code + "</errorCode></UPnPError></detail>"
            + "</s:Fault>" + ENVELOPE_END;
    }
}
