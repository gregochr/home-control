package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.TrapServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Each hostile payload, at each layer a speaker's text passes through. A payload with a DTD or an entity is
 * rejected wherever it sits; the XInclude one is only an element, so it is never followed. In every case a listening
 * socket proves that nothing was fetched.
 */
class AttackMatrixTest {

    private static final String DIDL_START = "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
        + "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" "
        + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">";

    /** One hostile payload and whether it carries a DTD. */
    enum Payload {
        EXTERNAL_ENTITY("attacks/xxe-external-entity.xml", true),
        BILLION_LAUGHS("attacks/billion-laughs.xml", true),
        DOCTYPE_WITHOUT_ENTITIES("attacks/doctype-no-entities.xml", true),
        XINCLUDE("attacks/xinclude.xml", false);

        private final String fixture;
        private final boolean dtd;

        Payload(String fixture, boolean dtd) {
            this.fixture = fixture;
            this.dtd = dtd;
        }
    }

    /** Where the payload sits. */
    enum Layer {
        SOAP_RESPONSE, SOAP_FAULT, ESCAPED_LAST_CHANGE, TRACK_METADATA, RES_MD
    }

    @FunctionalInterface
    private interface ThrowingCall {
        void run() throws Exception;
    }

    static Stream<Arguments> matrix() {
        return Stream.of(Payload.values()).flatMap(payload -> Stream.of(Layer.values())
            .map(layer -> Arguments.of(payload, layer)));
    }

    private static Optional<Rejection> rejectionOf(ThrowingCall call) throws Exception {
        try {
            call.run();
            return Optional.empty();
        } catch (XmlRejectedException e) {
            return Optional.of(e.rejection());
        }
    }

    /** What a payload that is not a DTD attack does at a layer: only an element, so only the layer's own checks. */
    private static Optional<Rejection> expectedForXInclude(Layer layer) {
        return switch (layer) {
            case SOAP_RESPONSE, ESCAPED_LAST_CHANGE -> Optional.of(Rejection.UNEXPECTED_STRUCTURE);
            case SOAP_FAULT, TRACK_METADATA, RES_MD -> Optional.empty();
        };
    }

    private static Optional<Rejection> run(Layer layer, String attack) throws Exception {
        LastChangeParser parser = new LastChangeParser(new TransportStates());
        return switch (layer) {
            case SOAP_RESPONSE -> rejectionOf(() -> SoapResponseParser.parse(attack, Action.PLAY));
            case SOAP_FAULT -> rejectionOf(() -> FaultParser.errorCode(attack));
            case ESCAPED_LAST_CHANGE -> rejectionOf(() -> {
                String propertySet = "<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"><e:property>"
                    + "<LastChange>" + SoapAnswers.escape(attack) + "</LastChange></e:property></e:propertyset>";
                parser.parse(PropertySetParser.parse(propertySet).get("LastChange"));
            });
            case TRACK_METADATA -> rejectionOf(() -> parser.parse("<Event><InstanceID val=\"0\">"
                + "<CurrentTrackMetaData val=\"" + SoapAnswers.attribute(attack) + "\"/></InstanceID></Event>"));
            case RES_MD -> rejectionOf(() -> BrowseParser.parse(Map.of("Result", DIDL_START
                + "<item id=\"FV:2/1\"><r:resMD>" + SoapAnswers.escape(attack) + "</r:resMD></item></DIDL-Lite>",
                "NumberReturned", "1", "TotalMatches", "1")));
        };
    }

    @ParameterizedTest(name = "{0} inside {1}")
    @MethodSource("matrix")
    void aPayloadIsRejectedOrHarmlessAtEveryLayerAndNothingIsFetched(Payload payload, Layer layer) throws Exception {
        try (TrapServer trap = new TrapServer()) {
            String attack = Fixtures.attack(payload.fixture, trap.url());

            Optional<Rejection> actual = run(layer, attack);

            assertThat(actual).isEqualTo(payload.dtd ? Optional.of(Rejection.DTD) : expectedForXInclude(layer));
            assertThat(trap.sawConnection()).isFalse();
        }
    }
}
