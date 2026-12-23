package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** The bounds of a station's head, exactly. */
class StationHeadTest {

    private static StationHead read(String headers) throws IOException {
        String head = "HTTP/1.1 200 OK\r\n" + headers + "\r\n";
        return StationHead.read(new ByteArrayInputStream(head.getBytes(StandardCharsets.US_ASCII)));
    }

    /** A header line of a length, without its end. */
    private static String line(int length) {
        return "a:" + "b".repeat(length - 2) + "\r\n";
    }

    @Test
    void asManyLinesAsTheLimitAreReadAndOneMoreIsNot() throws IOException {
        String most = "a:b\r\n".repeat(OutsideResponses.HEADER_LINES_MAX);
        assertThat(read(most).status()).isEqualTo(200);
        assertThatThrownBy(() -> read(most + "a:b\r\n")).isInstanceOf(IOException.class);
    }

    @Test
    void asManyBytesAsTheLimitAreReadAndOneMoreIsNot() throws IOException {
        int full = OutsideResponses.HEADER_LINE_MAX;
        String three = line(full).repeat(3);
        int rest = OutsideResponses.HEADER_BYTES_MAX - 3 * full;
        assertThat(read(three + line(rest)).status()).isEqualTo(200);
        assertThatThrownBy(() -> read(three + line(rest - 1) + line(2))).isInstanceOf(IOException.class);
    }

    @Test
    void itsTextShowsTheStatusAndNoHeader() throws IOException {
        assertThat(read("Location: http://secret.example.com/\r\n")).hasToString("StationHead[status=200]");
    }
}
