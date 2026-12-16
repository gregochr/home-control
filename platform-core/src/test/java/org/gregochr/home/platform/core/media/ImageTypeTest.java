package org.gregochr.home.platform.core.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ImageTypeTest {

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    private static void u16(ByteArrayOutputStream out, int value) {
        out.write(value >> 8);
        out.write(value);
    }

    private static void u32(ByteArrayOutputStream out, long value) {
        u16(out, (int) (value >> 16) & 0xFFFF);
        u16(out, (int) value & 0xFFFF);
    }

    /** A PNG header: the signature and an IHDR chunk, with no image data (the header is all that is read). */
    private static byte[] png(long width, long height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(PNG_SIGNATURE);
        u32(out, 13);
        out.writeBytes("IHDR".getBytes(StandardCharsets.US_ASCII));
        u32(out, width);
        u32(out, height);
        out.writeBytes(new byte[] {8, 2, 0, 0, 0});
        u32(out, 0);
        return out.toByteArray();
    }

    /** A JPEG header: SOI, an APP0 segment, and a start-of-frame segment with the given marker. */
    private static byte[] jpeg(int marker, int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(0xD8);
        out.write(0xFF);
        out.write(0xE0);
        u16(out, 16);
        out.writeBytes(new byte[14]);
        out.write(0xFF);
        out.write(marker);
        u16(out, 17);
        out.write(8);
        u16(out, height);
        u16(out, width);
        out.writeBytes(new byte[10]);
        return out.toByteArray();
    }

    private static Optional<ImageType.Image> inspect(byte[] body) {
        return ImageType.inspect(body);
    }

    @Test
    void aPngIsReadFromItsIhdr() {
        assertThat(inspect(png(640, 480))).contains(new ImageType.Image(ImageType.PNG, 640, 480));
    }

    @ParameterizedTest
    @ValueSource(ints = {0xC0, 0xC1, 0xC2})
    void aJpegIsReadFromItsStartOfFrameAfterAnApp0Segment(int marker) {
        assertThat(inspect(jpeg(marker, 640, 480))).contains(new ImageType.Image(ImageType.JPEG, 640, 480));
    }

    @Test
    void theMarkersThatAreNotFramesAreSkippedByTheirLength() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC4});
        u16(out, 3);
        out.write(0);
        out.writeBytes(jpegFrameOnly(0xC0, 11, 7));

        assertThat(inspect(out.toByteArray())).contains(new ImageType.Image(ImageType.JPEG, 11, 7));
    }

    @Test
    void fillBytesAndMarkersWithNoLengthBeforeTheFrameAreSkipped() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xFF, (byte) 0xD0, (byte) 0xFF,
            (byte) 0x01});
        out.writeBytes(jpegFrameOnly(0xC0, 9, 5));

        assertThat(inspect(out.toByteArray())).contains(new ImageType.Image(ImageType.JPEG, 9, 5));
    }

    private static byte[] jpegFrameOnly(int marker, int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(marker);
        u16(out, 17);
        out.write(8);
        u16(out, height);
        u16(out, width);
        out.writeBytes(new byte[10]);
        return out.toByteArray();
    }

    @Test
    void theTypesKnowTheirMediaTypes() {
        assertThat(ImageType.JPEG.mime()).isEqualTo("image/jpeg");
        assertThat(ImageType.PNG.mime()).isEqualTo("image/png");
    }

    @ParameterizedTest
    @CsvSource({"image/jpeg,JPEG", "IMAGE/PNG,PNG", "image/png; charset=binary,PNG", " image/jpeg ;q=1,JPEG"})
    void aContentTypeNamesATypeWhateverItsCaseAndParameters(String header, ImageType expected) {
        assertThat(ImageType.fromContentType(header)).contains(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/webp", "image/gif", "image/svg+xml", "text/html", "image/jpegx", "", "image/"})
    void anyOtherContentTypeNamesNothing(String header) {
        assertThat(ImageType.fromContentType(header)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"image/jpg,JPEG", "IMAGE/JPG; charset=x,JPEG", " image/jpg ;q=1,JPEG", "image/jpeg,JPEG",
        "image/png,PNG"})
    void aClaimedContentTypeTakesImageJpgAsAnAliasOfJpeg(String header, ImageType expected) {
        assertThat(ImageType.fromClaimedContentType(header)).contains(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/jpe", "image/pjpeg", "image/webp", "image/gif", "image/jpgx", "image/jpg2",
        "text/image/jpg", "xximage/jpg", "image/pjpg", "", "image/png2", ";image/jpg"})
    void aClaimedContentTypeStillNamesNothingForAnyOtherNearMiss(String header) {
        assertThat(ImageType.fromClaimedContentType(header)).isEmpty();
    }

    @Test
    void aMissingClaimedContentTypeNamesNothing() {
        assertThat(ImageType.fromClaimedContentType(null)).isEmpty();
    }

    @Test
    void theStrictReadingStillRefusesImageJpgAndTheAliasDoesNotChangeTheMediaType() {
        assertThat(ImageType.fromContentType("image/jpg")).isEmpty();
        assertThat(ImageType.fromClaimedContentType("image/jpg").orElseThrow().mime()).isEqualTo("image/jpeg");
    }

    @Test
    void aMissingContentTypeNamesNothing() {
        assertThat(ImageType.fromContentType(null)).isEmpty();
    }

    @Test
    void truncatedSignaturesAreRefused() {
        byte[] whole = png(10, 10);
        for (int length = 0; length < 29; length++) {
            assertThat(inspect(Arrays.copyOf(whole, length))).as("png of %d bytes", length).isEmpty();
        }
        assertThat(inspect(Arrays.copyOf(whole, 29))).contains(new ImageType.Image(ImageType.PNG, 10, 10));
        byte[] jpeg = jpeg(0xC0, 10, 10);
        for (int length = 0; length < 39; length++) {
            assertThat(inspect(Arrays.copyOf(jpeg, length))).as("jpeg of %d bytes", length).isEmpty();
        }
        assertThat(inspect(Arrays.copyOf(jpeg, 39))).contains(new ImageType.Image(ImageType.JPEG, 10, 10));
    }

    @Test
    void jpegBytesUnderAPngHeaderAreNotAPng() {
        byte[] jpeg = jpeg(0xC0, 10, 10);

        assertThat(inspect(jpeg)).map(ImageType.Image::type).contains(ImageType.JPEG);
        assertThat(inspect(png(10, 10))).map(ImageType.Image::type).contains(ImageType.PNG);
    }

    @Test
    void anIhdrThatIsNotFirstOrNotThirteenBytesLongIsRefused() {
        byte[] notFirst = png(10, 10);
        notFirst[12] = 'X';
        byte[] shortChunk = png(10, 10);
        shortChunk[11] = 12;

        assertThat(inspect(notFirst)).isEmpty();
        assertThat(inspect(shortChunk)).isEmpty();
    }

    @Test
    void aPngWithAWidthOverTwoToThe31IsRefusedNotWrapped() {
        assertThat(inspect(png(0x1_0000_0000L - 1, 10))).isEmpty();
        assertThat(inspect(png(10, 0x8000_0000L))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GIF89a\u0001\u0000\u0001\u0000", "GIF87a", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>",
        "<!DOCTYPE html><html></html>", "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ", "", "x"})
    void otherKindsOfBodyAreRefused(String text) {
        assertThat(inspect(text.getBytes(StandardCharsets.ISO_8859_1))).isEmpty();
    }

    @Test
    void anEmptyBodyIsRefused() {
        assertThat(inspect(new byte[0])).isEmpty();
    }

    @Test
    void fourThousandPixelsPassAndOneMoreFailsOnEachSide() {
        assertThat(inspect(png(4000, 1))).isPresent();
        assertThat(inspect(png(1, 4000))).isPresent();
        assertThat(inspect(png(4001, 1))).isEmpty();
        assertThat(inspect(png(1, 4001))).isEmpty();
        assertThat(inspect(jpeg(0xC0, 4000, 1))).isPresent();
        assertThat(inspect(jpeg(0xC0, 1, 4000))).isPresent();
        assertThat(inspect(jpeg(0xC0, 4001, 1))).isEmpty();
        assertThat(inspect(jpeg(0xC0, 1, 4001))).isEmpty();
    }

    @Test
    void bothDefaultLimitsCanBiteAtTheirOwnEdges() {
        assertThat(inspect(png(4000, 3000))).isPresent();
        assertThat(inspect(png(4000, 3001))).isEmpty();
        assertThat(inspect(png(3001, 4000))).isEmpty();
        assertThat(inspect(png(3464, 3464))).isPresent();
        assertThat(inspect(png(3465, 3465))).isEmpty();
    }

    @Test
    void twelveMegapixelsPassAndOnePixelMoreFailsWhenTheSideLimitAllowsIt() {
        ImageType.Limits wide = new ImageType.Limits(100_000, 12_000_000L);

        assertThat(ImageType.inspect(png(4000, 3000), wide)).isPresent();
        assertThat(ImageType.inspect(png(12_000_001, 1), wide)).isEmpty();
        assertThat(ImageType.inspect(png(3000, 4001), wide)).isEmpty();
        assertThat(ImageType.inspect(png(6000, 2000), wide)).isPresent();
        assertThat(ImageType.inspect(png(6000, 2001), wide)).isEmpty();
    }

    @Test
    void theDefaultLimitsAreFourThousandPixelsAndTwelveMegapixels() {
        assertThat(ImageType.Limits.DEFAULT).isEqualTo(new ImageType.Limits(4000, 12_000_000L));
    }

    @Test
    void theProductOfTwoLargeSidesDoesNotOverflow() {
        ImageType.Limits huge = new ImageType.Limits(Integer.MAX_VALUE, 12_000_000L);

        assertThat(ImageType.inspect(png(0x7FFF_FFFFL, 0x7FFF_FFFFL), huge)).isEmpty();
        assertThat(ImageType.inspect(png(65_536, 65_536), huge)).isEmpty();
    }

    @Test
    void zeroDimensionsAreRefused() {
        assertThat(inspect(png(0, 10))).isEmpty();
        assertThat(inspect(png(10, 0))).isEmpty();
        assertThat(inspect(jpeg(0xC0, 0, 10))).isEmpty();
        assertThat(inspect(jpeg(0xC0, 10, 0))).isEmpty();
    }

    @Test
    void aSegmentLengthThatRunsPastTheBodyIsRefused() {
        byte[] jpeg = jpeg(0xC0, 10, 10);
        // The APP0 segment claims 0x0FFF bytes.
        jpeg[4] = 0x0F;
        jpeg[5] = (byte) 0xFF;

        assertThat(inspect(jpeg)).isEmpty();
    }

    @Test
    void aFrameSegmentThatRunsPastTheBodyIsRefused() {
        byte[] jpeg = jpeg(0xC0, 10, 10);

        assertThat(inspect(Arrays.copyOf(jpeg, jpeg.length - 1))).isEmpty();
    }

    @Test
    void aSegmentLengthBelowTwoIsRefused() {
        byte[] jpeg = jpeg(0xC0, 10, 10);
        jpeg[4] = 0;
        jpeg[5] = 1;

        assertThat(inspect(jpeg)).isEmpty();
    }

    @Test
    void aFrameSegmentTooShortToHoldTheSizeIsRefused() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC0});
        u16(out, 7);
        out.writeBytes(new byte[5]);

        assertThat(inspect(out.toByteArray())).isEmpty();
    }

    @Test
    void aSegmentCutBeforeItsLengthIsRefused() {
        assertThat(inspect(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0})).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0xD9, 0xDA, 0x00})
    void aJpegWithNoFrameBeforeTheDataOrTheEndIsRefused(int marker) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) marker});
        u16(out, 12);
        out.writeBytes(jpegFrameOnly(0xC0, 10, 10));

        assertThat(inspect(out.toByteArray())).isEmpty();
    }

    @Test
    void aJpegWithNoStartOfFrameAtAllIsRefused() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0});
        u16(out, 4);
        out.writeBytes(new byte[2]);

        assertThat(inspect(out.toByteArray())).isEmpty();
    }

    @Test
    void theMarkersInsideTheFrameRangeThatAreNotFramesAreNotTakenForOne() {
        for (int marker : new int[] {0xC4, 0xC8, 0xCC}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) marker});
            u16(out, 17);
            out.write(8);
            u16(out, 9);
            u16(out, 9);
            out.writeBytes(new byte[10]);

            assertThat(inspect(out.toByteArray())).as("marker %02X", marker).isEmpty();
        }
    }

    @Test
    void aByteThatIsNotAMarkerWhereOneIsDueIsRefused() {
        byte[] jpeg = jpeg(0xC0, 10, 10);
        jpeg[20] = 0;

        assertThat(inspect(jpeg)).isEmpty();
    }

    @Test
    void theOnlyJpegSignatureIsFfD8Ff() {
        byte[] jpeg = jpeg(0xC0, 10, 10);
        jpeg[2] = 0;

        assertThat(inspect(jpeg)).isEmpty();
        jpeg[2] = (byte) 0xFF;
        jpeg[1] = (byte) 0xD9;
        assertThat(inspect(jpeg)).isEmpty();
        jpeg[1] = (byte) 0xD8;
        jpeg[0] = 0;
        assertThat(inspect(jpeg)).isEmpty();
    }

    @Test
    void theByteOfThePngSignatureThatDiffersIsRefused() {
        for (int at = 0; at < PNG_SIGNATURE.length; at++) {
            byte[] png = png(10, 10);
            png[at] ^= 1;

            assertThat(inspect(png)).as("signature byte %d", at).isEmpty();
        }
    }

    /** A JPEG built from raw segments after the start-of-image marker, so a test can place any marker. */
    private static byte[] jpegOf(int[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});
        for (int[] part : parts) {
            for (int value : part) {
                out.write(value);
            }
        }
        return out.toByteArray();
    }

    /** A start-of-frame segment of the given marker, 300 wide and 200 high. */
    private static int[] frame(int marker) {
        return new int[] {0xFF, marker, 0, 17, 8, 0, 200, 1, 44, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    }

    private static void assertDimensions(byte[] body, int width, int height) {
        assertThat(inspect(body)).contains(new ImageType.Image(ImageType.JPEG, width, height));
    }

    @ParameterizedTest
    @ValueSource(ints = {0xD9, 0xDA, 0x00})
    void nothingAfterTheEndOrTheDataOrAStuffedByteIsReadEvenIfItLooksLikeAFrame(int marker) {
        assertThat(inspect(jpegOf(new int[] {0xFF, marker, 0, 2}, frame(0xC0)))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0x01, 0xD0, 0xD7, 0xD8})
    void aMarkerWithNoLengthIsSkippedWhateverEndOfTheRangeItIsOn(int marker) {
        assertDimensions(jpegOf(new int[] {0xFF, marker}, frame(0xC0)), 300, 200);
    }

    @ParameterizedTest
    @ValueSource(ints = {0x02, 0x7F, 0xBF})
    void aMarkerBelowTheFramesIsSkippedByItsLengthNotTakenForAFrame(int marker) {
        int[] other = {0xFF, marker, 0, 11, 8, 0, 1, 0, 1, 1, 0, 0, 0};
        assertDimensions(jpegOf(other, frame(0xC0)), 300, 200);
    }

    @ParameterizedTest
    @ValueSource(ints = {0xC0, 0xC3, 0xC5, 0xC7, 0xC9, 0xCB, 0xCD, 0xCF})
    void everyFrameMarkerFromC0ToCfExceptTheThreeThatAreNotFramesIsAFrame(int marker) {
        assertDimensions(jpegOf(frame(marker)), 300, 200);
    }

    @Test
    void aSegmentOfTheLeastLengthTwoHasNoDataAndIsSkipped() {
        assertDimensions(jpegOf(new int[] {0xFF, 0xE0, 0, 2}, frame(0xC0)), 300, 200);
    }

    @Test
    void aLoneFillByteAtTheVeryEndIsRefusedWithoutReadingPastIt() {
        assertThat(inspect(jpegOf(new int[] {0xFF, 0xE0, 0, 2, 0xFF}))).isEmpty();
    }

    @Test
    void aFrameWhoseSegmentLengthIsExactlyTheMinimumIsRead() {
        assertDimensions(jpegOf(new int[] {0xFF, 0xC0, 0, 8, 8, 0, 200, 1, 44, 0}), 300, 200);
    }

    @Test
    void aFrameWhoseSegmentLengthIsOneUnderTheMinimumIsRefusedEvenWithRoomToRead() {
        assertThat(inspect(jpegOf(new int[] {0xFF, 0xC0, 0, 7, 8, 0, 200, 1, 44, 0, 0, 0}))).isEmpty();
    }

    @Test
    void aFrameSegmentThatEndsExactlyAtTheEndOfTheBodyIsReadAndOneByteLessIsNot() {
        byte[] exact = jpegOf(frame(0xC0));

        assertDimensions(exact, 300, 200);
        assertThat(inspect(Arrays.copyOf(exact, exact.length - 1))).isEmpty();
    }

    @Test
    void aPngWhoseIhdrEndsExactlyAtTheEndOfTheBodyIsReadAndOneByteLessIsNot() {
        byte[] full = png(300, 200);

        assertThat(inspect(Arrays.copyOf(full, 29))).contains(new ImageType.Image(ImageType.PNG, 300, 200));
        assertThat(inspect(Arrays.copyOf(full, 28))).isEmpty();
    }

    @Test
    void aPngSideOfTwoToThe31OrMoreReadsAsTheLargestIntSoEveryLimitRefusesIt() {
        ImageType.Limits all = new ImageType.Limits(Integer.MAX_VALUE, Long.MAX_VALUE);
        ImageType.Limits nearlyAll = new ImageType.Limits(Integer.MAX_VALUE - 1, Long.MAX_VALUE);

        assertThat(ImageType.inspect(png(0x7FFF_FFFFL, 1), all))
            .contains(new ImageType.Image(ImageType.PNG, Integer.MAX_VALUE, 1));
        assertThat(ImageType.inspect(png(1, 0x7FFF_FFFFL), all))
            .contains(new ImageType.Image(ImageType.PNG, 1, Integer.MAX_VALUE));
        assertThat(ImageType.inspect(png(0x8000_0000L, 1), all))
            .contains(new ImageType.Image(ImageType.PNG, Integer.MAX_VALUE, 1));
        assertThat(ImageType.inspect(png(1, 0xFFFF_FFFFL), all))
            .contains(new ImageType.Image(ImageType.PNG, 1, Integer.MAX_VALUE));
        assertThat(ImageType.inspect(png(0x8000_0000L, 1), nearlyAll)).isEmpty();
        assertThat(ImageType.inspect(png(1, 0x8000_0000L), nearlyAll)).isEmpty();
        assertThat(inspect(png(0x8000_0000L, 1))).isEmpty();
    }

    @Test
    void aJpegWhoseThirdByteIsNotAMarkerIsNotAJpeg() {
        assertThat(inspect(new byte[] {(byte) 0xFF, (byte) 0xD8, 0x00, (byte) 0xFF, (byte) 0xC0})).isEmpty();
        assertThat(inspect(new byte[] {(byte) 0xFF, (byte) 0xD8})).isEmpty();
    }

    @Test
    void aContentTypeThatStartsWithAParameterSeparatorNamesNothing() {
        assertThat(ImageType.fromContentType(";image/png")).isEmpty();
        assertThat(ImageType.fromContentType("image/png;")).contains(ImageType.PNG);
    }
}
