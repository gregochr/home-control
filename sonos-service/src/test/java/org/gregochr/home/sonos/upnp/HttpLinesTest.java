package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The bounded line reader. */
class HttpLinesTest {

    private static String read(String text, int limit) throws IOException {
        return HttpLines.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)), limit);
    }

    @Test
    void aLineOfExactlyTheLimitIsReadAndOneMoreIsNot() throws IOException {
        assertThat(read("abcd\r\n", 4)).isEqualTo("abcd");
        assertThat(read("abcde\r\n", 4)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\n", "a\rb", "a\r\0"})
    void aBareLineFeedOrCarriageReturnIsNoLine(String text) throws IOException {
        assertThat(read(text, 4)).isNull();
    }
}
