package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.testing.Images;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What the bounded HTTP/1.1 reader accepts, refuses, and never trusts: every framing rule, at and over its limit. */
class OutsideResponsesTest {

    private static final long CAP = 1_024;
    private static final byte[] PNG = Images.png(300, 300);
    private static final String CRLF = "\r\n";

    private static byte[] join(String head, byte[] body) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(head.getBytes(StandardCharsets.ISO_8859_1));
        bytes.writeBytes(body);
        return bytes.toByteArray();
    }

    private static String head(String status, String... headers) {
        StringBuilder text = new StringBuilder(status).append(CRLF);
        for (String header : headers) {
            text.append(header).append(CRLF);
        }
        return text.append(CRLF).toString();
    }

    private static String okHead(String... headers) {
        return head("HTTP/1.1 200 OK", headers);
    }

    private static ArtResult read(byte[] wire) throws IOException {
        return OutsideResponses.read(new ByteArrayInputStream(wire), CAP);
    }

    private static ArtResult read(String head, byte[] body) throws IOException {
        return read(join(head, body));
    }

    private static ArtResult read(String wire) throws IOException {
        return read(wire.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static ArtResult.Refused bad() {
        return new ArtResult.Refused(ArtRefusal.BAD_RESPONSE);
    }

    private static String png(String... extra) {
        String[] headers = new String[extra.length + 2];
        headers[0] = "Content-Type: image/png";
        headers[1] = "Content-Length: " + PNG.length;
        System.arraycopy(extra, 0, headers, 2, extra.length);
        return okHead(headers);
    }

    private static String chunk(int size, byte[] body, int from) {
        return Integer.toHexString(size) + CRLF + new String(body, from, size, StandardCharsets.ISO_8859_1) + CRLF;
    }

    @Test
    void aPngWithItsLengthIsAnImage() throws IOException {
        assertThat(read(png(), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
    }

    @Test
    void aJpegIsAnImage() throws IOException {
        byte[] jpeg = Images.jpeg(300, 300);
        String head = okHead("Content-Type: image/jpeg", "Content-Length: " + jpeg.length);

        assertThat(read(head, jpeg)).isEqualTo(new ArtResult.Image(ImageType.JPEG, jpeg));
    }

    @Test
    void aJpegSentAsImageJpgIsAnImageOfTypeJpeg() throws IOException {
        byte[] jpeg = Images.jpeg(300, 300);
        String head = okHead("Content-Type: image/jpg", "Content-Length: " + jpeg.length);

        assertThat(read(head, jpeg)).isEqualTo(new ArtResult.Image(ImageType.JPEG, jpeg));
    }

    @Test
    void aPngOrGarbageSentAsImageJpgIsRefusedAsContent() throws IOException {
        String png = okHead("Content-Type: image/jpg", "Content-Length: " + PNG.length);
        byte[] garbage = "<html>".getBytes(StandardCharsets.UTF_8);
        String other = okHead("Content-Type: image/jpg", "Content-Length: " + garbage.length);

        assertThat(read(png, PNG)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
        assertThat(read(other, garbage)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
    }

    @Test
    void headerNamesAndValuesAreReadInAnyCaseAndSpacing() throws IOException {
        String head = okHead("content-type:\t image/png ", "CONTENT-LENGTH:" + PNG.length);

        assertThat(read(head, PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
    }

    @Test
    void anHttp10StatusLineIsAccepted() throws IOException {
        String head = head("HTTP/1.0 200", "Content-Type: image/png", "Content-Length: " + PNG.length);

        assertThat(read(head, PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
    }

    @Test
    void aBodyWithNoLengthIsReadToTheEndOfTheConnection() throws IOException {
        assertThat(read(okHead("Content-Type: image/png"), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTP/2 200 OK", "HTTP/1.1 20 OK", "HTTP/1.1 2000 OK", "HTTP/1.1 200OK", "ICY 200 OK",
        "HTTP/1.1  200 OK", "http/1.1 200 OK", "", "HTTP/1.1 abc"})
    void aStatusLineThatIsNotHttp1IsRefused(String status) throws IOException {
        assertThat(read(head(status, "Content-Length: 0"))).isEqualTo(bad());
    }

    @Test
    void aStatusLineAtTheLimitIsAcceptedAndOneOverIsRefused() throws IOException {
        String prefix = "HTTP/1.1 404 ";
        String atLimit = prefix + "x".repeat(OutsideResponses.STATUS_LINE_MAX - prefix.length());

        assertThat(read(head(atLimit))).isEqualTo(new ArtResult.NotFound());
        assertThat(read(head(atLimit + "x"))).isEqualTo(bad());
    }

    @Test
    void aHeaderLineAtTheLimitIsAcceptedAndOneOverIsRefused() throws IOException {
        String name = "X-Pad: ";
        String atLimit = name + "x".repeat(OutsideResponses.HEADER_LINE_MAX - name.length());

        assertThat(read(png(atLimit), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(read(png(atLimit + "x"), PNG)).isEqualTo(bad());
    }

    @Test
    void sixtyFourHeaderLinesAreAcceptedAndSixtyFiveAreRefused() throws IOException {
        String[] sixtyTwo = new String[OutsideResponses.HEADER_LINES_MAX - 2];
        for (int at = 0; at < sixtyTwo.length; at++) {
            sixtyTwo[at] = "X-" + at + ": y";
        }

        assertThat(read(png(sixtyTwo), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        String[] sixtyThree = Arrays.copyOf(sixtyTwo, sixtyTwo.length + 1);
        sixtyThree[sixtyTwo.length] = "X-last: y";
        assertThat(read(png(sixtyThree), PNG)).isEqualTo(bad());
    }

    @Test
    void headersTotallingTheLimitAreAcceptedAndOneByteOverIsRefused() throws IOException {
        int fixed = ("Content-Type: image/png").length() + ("Content-Length: " + PNG.length).length();
        String name = "X-Pad: ";
        int room = OutsideResponses.HEADER_BYTES_MAX - fixed;
        String first = name + "x".repeat(OutsideResponses.HEADER_LINE_MAX - name.length());
        String second = name + "x".repeat(OutsideResponses.HEADER_LINE_MAX - name.length());
        String third = name + "x".repeat(OutsideResponses.HEADER_LINE_MAX - name.length());
        int left = room - first.length() - second.length() - third.length();
        String last = name + "x".repeat(left - name.length());

        assertThat(read(png(first, second, third, last), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(read(png(first, second, third, last + "x"), PNG)).isEqualTo(bad());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badHeaders")
    void aHeaderThatBreaksARuleIsRefused(String name, String[] headers) throws IOException {
        assertThat(read(okHead(headers), PNG)).as(name).isEqualTo(bad());
    }

    static Stream<Arguments> badHeaders() {
        return Stream.of(
            Arguments.of("a folded line", new String[] {"Content-Type: image/png", " folded: yes"}),
            Arguments.of("a tab-folded line", new String[] {"Content-Type: image/png", "\tfolded: yes"}),
            Arguments.of("no colon", new String[] {"Content-Type image/png"}),
            Arguments.of("an empty name", new String[] {": image/png"}),
            Arguments.of("a space before the colon", new String[] {"Content-Type : image/png"}),
            Arguments.of("a control character in a value", new String[] {"X-Bad: a\u0001b"}),
            Arguments.of("a delete character in a value", new String[] {"X-Bad: a\u007fb"}),
            Arguments.of("a length with a chunked encoding",
                new String[] {"Content-Length: 5", "Transfer-Encoding: chunked"}),
            Arguments.of("a duplicate length", new String[] {"Content-Length: 5", "Content-Length: 5"}),
            Arguments.of("a conflicting length", new String[] {"Content-Length: 5", "content-length: 6"}),
            Arguments.of("a negative length", new String[] {"Content-Length: -1"}),
            Arguments.of("a length with a sign", new String[] {"Content-Length: +5"}),
            Arguments.of("a length with a unit", new String[] {"Content-Length: 5 bytes"}),
            Arguments.of("an empty length", new String[] {"Content-Length:"}),
            Arguments.of("an overflowing length", new String[] {"Content-Length: 99999999999999999999"}),
            Arguments.of("a gzip transfer coding", new String[] {"Transfer-Encoding: gzip"}),
            Arguments.of("a stacked transfer coding", new String[] {"Transfer-Encoding: gzip, chunked"}),
            Arguments.of("a duplicate transfer coding",
                new String[] {"Transfer-Encoding: chunked", "Transfer-Encoding: chunked"}),
            Arguments.of("a gzip content coding", new String[] {"Content-Encoding: gzip"}),
            Arguments.of("a duplicate content coding",
                new String[] {"Content-Encoding: identity", "Content-Encoding: identity"}),
            Arguments.of("a duplicate content type",
                new String[] {"Content-Type: image/png", "Content-Type: image/png"}));
    }

    @Test
    void anIdentityContentEncodingIsAccepted() throws IOException {
        assertThat(read(png("Content-Encoding: Identity"), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
    }

    @Test
    void aBareLineFeedEndsNoLine() throws IOException {
        assertThat(read("HTTP/1.1 200 OK\nContent-Length: 0\n\n")).isEqualTo(bad());
    }

    @Test
    void aCarriageReturnNotFollowedByALineFeedIsRefused() throws IOException {
        assertThat(read("HTTP/1.1 200 OK\rX: y\r\n\r\n")).isEqualTo(bad());
    }

    @Test
    void anAnswerCutOffInTheHeadersIsAnError() {
        assertThatThrownBy(() -> read("HTTP/1.1 200 OK\r\nContent-Type: image/png"))
            .isInstanceOf(EOFException.class);
        assertThatThrownBy(() -> read("")).isInstanceOf(EOFException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTP/1.1 200 OK\r", "HTTP/1.1 200 OK\r\nContent-Type: image/png\r",
        "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nTransfer-Encoding: chunked\r\n\r\n1a2b\r"})
    void anAnswerCutOffRightAfterACarriageReturnIsAnErrorAndNotABadAnswer(String wire) {
        assertThatThrownBy(() -> read(wire)).isInstanceOf(EOFException.class);
    }

    @Test
    void interimAnswersAreSkippedUpToFour() throws IOException {
        String interim = head("HTTP/1.1 103 Early Hints", "Link: </x>; rel=preload");
        String four = interim.repeat(OutsideResponses.INTERIM_MAX);

        assertThat(read(four + png(), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(read(four + interim + png(), PNG)).isEqualTo(bad());
    }

    @ParameterizedTest
    @ValueSource(ints = {300, 301, 302, 303, 307, 308, 399})
    void aRedirectIsRefusedAndNeverFollowed(int status) throws IOException {
        assertThat(read(head("HTTP/1.1 " + status + " Moved", "Location: https://other.example.org/")))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.REDIRECT));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 410, 429, 499})
    void aClientErrorMeansNoArt(int status) throws IOException {
        assertThat(read(head("HTTP/1.1 " + status + " No"))).isEqualTo(new ArtResult.NotFound());
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 599})
    void aServerErrorIsAnErrorOfTheHost(int status) throws IOException {
        assertThat(read(head("HTTP/1.1 " + status + " No"))).isEqualTo(new ArtResult.SpeakerError());
    }

    @ParameterizedTest
    @ValueSource(ints = {201, 204, 206, 299, 600})
    void anyOtherFinalStatusIsNoArt(int status) throws IOException {
        assertThat(read(head("HTTP/1.1 " + status + " X"))).isEqualTo(bad());
    }

    @Test
    void aBodyOverTheCapIsTooLargeWhetherDeclaredOrRead() throws IOException {
        byte[] over = Images.png(300, 300, (int) CAP);
        String declared = okHead("Content-Type: image/png", "Content-Length: " + over.length);
        String undeclared = okHead("Content-Type: image/png");

        assertThat(read(declared, over)).isEqualTo(new ArtResult.Refused(ArtRefusal.TOO_LARGE));
        assertThat(read(undeclared, over)).isEqualTo(new ArtResult.Refused(ArtRefusal.TOO_LARGE));
    }

    @Test
    void aBodyExactlyAtTheCapIsAccepted() throws IOException {
        byte[] atCap = Images.png(300, 300, (int) CAP - PNG.length);
        assertThat(atCap).hasSize((int) CAP);

        assertThat(read(okHead("Content-Type: image/png", "Content-Length: " + CAP), atCap))
            .isEqualTo(new ArtResult.Image(ImageType.PNG, atCap));
        assertThat(read(okHead("Content-Type: image/png"), atCap))
            .isEqualTo(new ArtResult.Image(ImageType.PNG, atCap));
    }

    @Test
    void aBodyOneByteOverTheCapIsTooLargeEvenWithoutALength() throws IOException {
        byte[] oneOver = Images.png(300, 300, (int) CAP + 1 - PNG.length);

        assertThat(read(okHead("Content-Type: image/png"), oneOver))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.TOO_LARGE));
    }

    @Test
    void aBodyShorterThanItsLengthIsAnErrorNeverArt() {
        String head = okHead("Content-Type: image/png", "Content-Length: " + (PNG.length + 1));

        assertThatThrownBy(() -> read(head, PNG)).isInstanceOf(EOFException.class);
    }

    @Test
    void aChunkedBodyIsJoined() throws IOException {
        int half = PNG.length / 2;
        String body = chunk(half, PNG, 0) + chunk(PNG.length - half, PNG, half) + "0" + CRLF + CRLF;

        assertThat(read(okHead("Content-Type: image/png", "Transfer-Encoding: chunked") + body))
            .isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
    }

    @Test
    void chunkSizesAreReadInUpperAndLowerCaseHex() throws IOException {
        byte[] body = Images.png(300, 300, 0x2A - PNG.length + 1);
        String text = okHead("Content-Type: image/png", "Transfer-Encoding: Chunked")
            + Integer.toHexString(body.length).toUpperCase(Locale.ROOT) + CRLF
            + new String(body, StandardCharsets.ISO_8859_1) + CRLF + "0" + CRLF + CRLF;

        assertThat(read(text)).isEqualTo(new ArtResult.Image(ImageType.PNG, body));
    }

    @Test
    void chunkedTrailersAreSkipped() throws IOException {
        String body = chunk(PNG.length, PNG, 0) + "0" + CRLF + "X-Trailer: y" + CRLF + CRLF;

        assertThat(read(okHead("Content-Type: image/png", "Transfer-Encoding: chunked") + body))
            .isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
    }

    @Test
    void aFoldedEndlessOrOversizedTrailerIsRefused() throws IOException {
        String chunked = okHead("Content-Type: image/png", "Transfer-Encoding: chunked") + chunk(PNG.length, PNG, 0);
        String folded = chunked + "0" + CRLF + " folded" + CRLF + CRLF;
        String endless = chunked + "0" + CRLF + ("X: y" + CRLF).repeat(OutsideResponses.HEADER_LINES_MAX + 1) + CRLF;
        String limit = chunked + "0" + CRLF + ("X: y" + CRLF).repeat(OutsideResponses.HEADER_LINES_MAX) + CRLF;

        assertThat(read(folded)).isEqualTo(bad());
        assertThat(read(endless)).isEqualTo(bad());
        assertThat(read(limit)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        String pad = ("X-Pad: " + "x".repeat(OutsideResponses.HEADER_LINE_MAX - 7) + CRLF)
            .repeat(OutsideResponses.HEADER_BYTES_MAX / OutsideResponses.HEADER_LINE_MAX);
        assertThat(read(chunked + "0" + CRLF + pad + CRLF)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(read(chunked + "0" + CRLF + pad + "X: y" + CRLF + CRLF)).isEqualTo(bad());
    }

    @Test
    void aChunkLargerThanTheCapIsTooLargeBeforeItIsRead() throws IOException {
        String text = okHead("Content-Type: image/png", "Transfer-Encoding: chunked")
            + Long.toHexString(CAP + 1) + CRLF;

        assertThat(read(text)).isEqualTo(new ArtResult.Refused(ArtRefusal.TOO_LARGE));
    }

    @Test
    void chunksTogetherOverTheCapAreTooLarge() throws IOException {
        byte[] half = Images.png(300, 300, (int) CAP / 2 + 1 - PNG.length);
        String one = Integer.toHexString(half.length) + CRLF + new String(half, StandardCharsets.ISO_8859_1) + CRLF;

        assertThat(read(okHead("Content-Type: image/png", "Transfer-Encoding: chunked") + one + one))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.TOO_LARGE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "zz", "123456789", "-1", "10;ext=1", " 10", "0x10"})
    void aBadChunkSizeIsRefused(String size) throws IOException {
        String text = okHead("Content-Type: image/png", "Transfer-Encoding: chunked") + size + CRLF + "x" + CRLF;

        assertThat(read(text)).isEqualTo(bad());
    }

    @Test
    void aChunkNotFollowedByALineEndIsRefused() throws IOException {
        String text = okHead("Content-Type: image/png", "Transfer-Encoding: chunked")
            + Integer.toHexString(PNG.length) + CRLF + new String(PNG, StandardCharsets.ISO_8859_1) + "ZZ";

        assertThat(read(text)).isEqualTo(bad());
    }

    @Test
    void aChunkedBodyWithNoFinalChunkIsAnError() {
        String text = okHead("Content-Type: image/png", "Transfer-Encoding: chunked") + chunk(PNG.length, PNG, 0);

        assertThatThrownBy(() -> read(text)).isInstanceOf(EOFException.class);
    }

    @Test
    void aConnectionClosedInsideAChunkIsAnError() {
        String text = okHead("Content-Type: image/png", "Transfer-Encoding: chunked")
            + Integer.toHexString(PNG.length) + CRLF + new String(PNG, 0, 10, StandardCharsets.ISO_8859_1);

        assertThatThrownBy(() -> read(text)).isInstanceOf(EOFException.class);
    }

    @Test
    void aBodyThatIsNotAnImageIsRefusedByTheSharedCheck() throws IOException {
        byte[] html = "<html></html>".getBytes(StandardCharsets.US_ASCII);

        assertThat(read(okHead("Content-Type: text/html", "Content-Length: " + html.length), html))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT_TYPE));
        assertThat(read(okHead("Content-Type: image/png", "Content-Length: " + html.length), html))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
        assertThat(read(okHead("Content-Length: " + PNG.length), PNG))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT_TYPE));
    }

    @Test
    void aTypeThatDisagreesWithTheBytesAndAnImageThatIsTooBigAreRefused() throws IOException {
        byte[] huge = Images.png(5_000, 5_000);

        assertThat(read(okHead("Content-Type: image/jpeg", "Content-Length: " + PNG.length), PNG))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
        assertThat(read(okHead("Content-Type: image/png", "Content-Length: " + huge.length), huge))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.DIMENSIONS));
    }

    private static String chunkedHead(String... extra) {
        String[] headers = new String[extra.length + 1];
        headers[0] = "Content-Type: image/png";
        System.arraycopy(extra, 0, headers, 1, extra.length);
        return okHead(headers);
    }

    private static String wholeChunkedBody() {
        return chunk(PNG.length, PNG, 0) + "0" + CRLF + CRLF;
    }

    static Stream<Arguments> badFramingWithAValidChunkedBody() {
        return Stream.of(
            Arguments.of("a gzip transfer coding", new String[] {"Transfer-Encoding: gzip"}),
            Arguments.of("a stacked transfer coding", new String[] {"Transfer-Encoding: gzip, chunked"}),
            Arguments.of("a length with a chunked encoding",
                new String[] {"Content-Length: " + PNG.length, "Transfer-Encoding: chunked"}),
            Arguments.of("a duplicate transfer coding",
                new String[] {"Transfer-Encoding: chunked", "Transfer-Encoding: chunked"}),
            Arguments.of("a gzip content coding", new String[] {"Transfer-Encoding: chunked",
                "Content-Encoding: gzip"}));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badFramingWithAValidChunkedBody")
    void framingThatBreaksARuleIsRefusedEvenWhenTheBodyIsWellFormed(String name, String[] headers)
            throws IOException {
        assertThat(read(chunkedHead(headers) + wholeChunkedBody())).as(name).isEqualTo(bad());
    }

    @Test
    void aTabInsideAValueIsAcceptedButAControlOrDeleteCharacterIsNot() throws IOException {
        assertThat(read(png("X-Ok: a\tb"), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(read(png("X-Bad: a\u0000b"), PNG)).isEqualTo(bad());
        assertThat(read(png("X-Bad: a\u007fb"), PNG)).isEqualTo(bad());
    }

    @Test
    void chunksTotallingExactlyTheCapAreAcceptedAndOneByteMoreIsNot() throws IOException {
        byte[] atCap = Images.png(300, 300, (int) CAP - PNG.length);
        int half = atCap.length / 2;
        String head = okHead("Content-Type: image/png", "Transfer-Encoding: chunked");
        String split = chunk(half, atCap, 0) + chunk(atCap.length - half, atCap, half);

        assertThat(read(head + split + "0" + CRLF + CRLF)).isEqualTo(new ArtResult.Image(ImageType.PNG, atCap));
        assertThat(read(head + split + "1" + CRLF + "x" + CRLF + "0" + CRLF + CRLF))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.TOO_LARGE));
    }

    @Test
    void textBetweenAChunkAndTheNextChunkIsRefused() throws IOException {
        String text = okHead("Content-Type: image/png", "Transfer-Encoding: chunked") + chunk(PNG.length, PNG, 0)
            + "junk" + CRLF + "0" + CRLF + CRLF;

        assertThat(read(text)).isEqualTo(bad());
    }

    @Test
    void aTabFoldedTrailerIsRefused() throws IOException {
        String text = okHead("Content-Type: image/png", "Transfer-Encoding: chunked") + chunk(PNG.length, PNG, 0)
            + "0" + CRLF + "\tfolded" + CRLF + CRLF;

        assertThat(read(text)).isEqualTo(bad());
    }

    @Test
    void aCarriageReturnInsideALineEndsNothing() throws IOException {
        assertThat(read(png("X-A: b\r?"), PNG)).isEqualTo(bad());
    }

    @Test
    void aHundredContinueIsInterimAndAStatusBelowItIsRefused() throws IOException {
        assertThat(read(head("HTTP/1.1 100 Continue") + png(), PNG))
            .isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(read(head("HTTP/1.1 199 Early") + png(), PNG)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(read(head("HTTP/1.1 099 Low") + png(), PNG)).isEqualTo(bad());
    }

    @Test
    void aLengthThatWouldWrapAnIntIsTooLargeAndNeverReadAsASmallOne() throws IOException {
        String head = okHead("Content-Type: image/png", "Content-Length: " + (1L << 32));

        assertThat(read(head, PNG)).isEqualTo(new ArtResult.Refused(ArtRefusal.TOO_LARGE));
    }
}
