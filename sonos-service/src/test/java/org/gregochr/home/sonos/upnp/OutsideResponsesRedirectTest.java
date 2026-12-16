package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.Fetched;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Which 3xx answers of an outside host are handed back as a move (ADR-0034), and that no body is read. */
class OutsideResponsesRedirectTest {

    private static final long CAP = 1_024;
    private static final String CRLF = "\r\n";
    private static final Fetched REFUSED = new Fetched.Done(new ArtResult.Refused(ArtRefusal.REDIRECT));

    private static Fetched read(String wire) throws IOException {
        return OutsideResponses.read(new ByteArrayInputStream(wire.getBytes(StandardCharsets.ISO_8859_1)), CAP);
    }

    private static String redirect(int status, String... headers) {
        StringBuilder text = new StringBuilder("HTTP/1.1 ").append(status).append(" Moved").append(CRLF);
        for (String header : headers) {
            text.append(header).append(CRLF);
        }
        return text.append(CRLF).toString();
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 303, 307, 308})
    void eachOfTheFiveFollowedStatusesWithOneLocationIsAMove(int status) throws IOException {
        assertThat(read(redirect(status, "Location: /next.jpg?t=1"))).isEqualTo(new Fetched.Moved("/next.jpg?t=1"));
    }

    @ParameterizedTest
    @ValueSource(ints = {300, 304, 305, 306, 309, 399})
    void anyOtherThreeHundredIsRefusedEvenWithALocation(int status) throws IOException {
        assertThat(read(redirect(status, "Location: /next.jpg"))).isEqualTo(REFUSED);
    }

    @Test
    void aMoveWithoutALocationIsRefused() throws IOException {
        assertThat(read(redirect(302, "Content-Length: 0"))).isEqualTo(REFUSED);
    }

    @Test
    void twoLocationsAreRefusedWhetherOrNotTheyAgree() throws IOException {
        assertThat(read(redirect(302, "Location: /a", "Location: /b"))).isEqualTo(REFUSED);
        assertThat(read(redirect(302, "Location: /a", "location: /a"))).isEqualTo(REFUSED);
    }

    @Test
    void theNameOfTheHeaderIsCaseInsensitiveAndItsValueIsTrimmed() throws IOException {
        assertThat(read(redirect(301, "LOCATION:   /a.jpg  "))).isEqualTo(new Fetched.Moved("/a.jpg"));
    }

    @Test
    void aMoveAfterInterimAnswersIsStillAMove() throws IOException {
        String wire = "HTTP/1.1 103 Early Hints" + CRLF + "Link: </x>; rel=preload" + CRLF + CRLF
            + redirect(302, "Location: /a.jpg");

        assertThat(read(wire)).isEqualTo(new Fetched.Moved("/a.jpg"));
    }

    @Test
    void aLocationWithAControlCharacterIsABadResponse() throws IOException {
        assertThat(read(redirect(302, "Location: /a\u0001b")))
            .isEqualTo(new Fetched.Done(new ArtResult.Refused(ArtRefusal.BAD_RESPONSE)));
    }

    @Test
    void bytesAboveAsciiAreReadAsLatinOneSoTheArtLayerSeesAndRefusesThem() throws IOException {
        assertThat(read(redirect(302, "Location: https://café.example.com/x")))
            .isEqualTo(new Fetched.Moved("https://café.example.com/x"));
    }

    @Test
    void theBodyOfAMoveIsNeverRead() throws IOException {
        byte[] head = redirect(302, "Location: /a.jpg", "Content-Length: 1000000")
            .getBytes(StandardCharsets.ISO_8859_1);
        InputStream headOnly = new InputStream() {
            private int at;

            @Override
            public int read() {
                if (at >= head.length) {
                    throw new AssertionError("The body of a redirect was read");
                }
                return head[at++] & 0xFF;
            }
        };

        assertThat(OutsideResponses.read(headOnly, CAP)).isEqualTo(new Fetched.Moved("/a.jpg"));
    }

    @Test
    void aMovesTextIsNotShown() {
        assertThat(new Fetched.Moved("https://x.example.com/secret?token=1")).hasToString("Moved[redacted]");
    }
}
