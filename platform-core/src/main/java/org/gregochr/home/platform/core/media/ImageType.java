package org.gregochr.home.platform.core.media;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * The two kinds of image the platform will pass on, JPEG and PNG, told by their bytes and never decoded. A caller
 * that fetched an image from a device checks the bytes against the {@code Content-Type} the device claimed, and
 * refuses a size the limits do not allow, with {@link #inspect(byte[])}. Only the header is read: a PNG's
 * {@code IHDR} chunk, and a JPEG's segments up to the first start-of-frame marker.
 *
 * <p>WebP, GIF, SVG and anything else are refused. Pure and Spring-free.
 */
public enum ImageType {

    /** A JPEG: starts {@code FF D8 FF}. */
    JPEG("image/jpeg"),

    /** A PNG: starts with the eight-byte PNG signature. */
    PNG("image/png");

    /**
     * What an image may measure.
     *
     * @param maxSide the most pixels on a side
     * @param maxPixels the most pixels in all
     */
    public record Limits(int maxSide, long maxPixels) {

        /** The platform limits: 4,000 px a side and 12 megapixels, so each can refuse what the other lets by. */
        public static final Limits DEFAULT = new Limits(4_000, 12_000_000L);
    }

    /**
     * An image whose header was read and whose size is within the limits.
     *
     * @param type its type
     * @param width its width in pixels
     * @param height its height in pixels
     */
    public record Image(ImageType type, int width, int height) {
    }

    private static final String JPEG_ALIAS = "image/jpg";
    private static final int OCTET = 0xFF;
    private static final int OCTET_BITS = 8;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final int PNG_CHUNK_AT = 8;
    private static final int PNG_IHDR_LENGTH = 13;
    private static final int PNG_IHDR_END = PNG_CHUNK_AT + 4 + 4 + PNG_IHDR_LENGTH;
    private static final byte[] PNG_IHDR = {'I', 'H', 'D', 'R'};
    private static final int JPEG_MARKER = 0xFF;
    private static final int JPEG_SOI = 0xD8;
    private static final byte[] JPEG_SIGNATURE = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final int NO_SEGMENT = -1;
    private static final int JPEG_FIRST_SOF = 0xC0;
    private static final int JPEG_LAST_SOF = 0xCF;
    private static final int JPEG_DHT = 0xC4;
    private static final int JPEG_JPG = 0xC8;
    private static final int JPEG_DAC = 0xCC;
    private static final int JPEG_TEM = 0x01;
    private static final int JPEG_FIRST_RST = 0xD0;
    private static final int JPEG_LAST_RST = 0xD7;
    private static final int JPEG_EOI = 0xD9;
    private static final int JPEG_SOS = 0xDA;
    private static final int JPEG_SOF_MIN_LENGTH = 8;
    private static final int JPEG_SOF_HEIGHT_AT = 5;
    private static final int JPEG_SOF_WIDTH_AT = 7;

    private final String mime;

    ImageType(String mime) {
        this.mime = mime;
    }

    /**
     * The media type that names this type.
     *
     * @return {@code image/jpeg} or {@code image/png}
     */
    public String mime() {
        return mime;
    }

    /**
     * Reads a {@code Content-Type} header value: the parameters are ignored, the case is not significant.
     *
     * @param contentType the header value, or null
     * @return the type it names, or empty for a missing value or any other media type
     */
    public static Optional<ImageType> fromContentType(String contentType) {
        return named(mediaType(contentType));
    }

    /**
     * Reads the {@code Content-Type} a device or an outside host claimed for an image, as
     * {@link #fromContentType(String)} does, and also takes {@code image/jpg}, the non-standard name some hosts
     * (CloudFront, for one) send for a JPEG. It is an alias for JPEG and nothing more: the bytes must still be a
     * JPEG, and what this service sends on is always {@code image/jpeg} ({@link #mime()}). No other near miss
     * ({@code image/pjpeg}, {@code image/jpe}) is accepted.
     *
     * @param contentType the header value, or null
     * @return the type it names, or empty for a missing value or any other media type
     */
    public static Optional<ImageType> fromClaimedContentType(String contentType) {
        String name = mediaType(contentType);
        return JPEG_ALIAS.equals(name) ? Optional.of(JPEG) : named(name);
    }

    private static String mediaType(String contentType) {
        return contentType == null ? "" : contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
    }

    private static Optional<ImageType> named(String name) {
        for (ImageType type : values()) {
            if (type.mime.equals(name)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }

    /**
     * Reads an image's header and checks it against the {@linkplain Limits#DEFAULT default limits}.
     *
     * @param body the image's bytes
     * @return the image, or empty if it is not a JPEG or PNG, is truncated or malformed, or is too big
     */
    public static Optional<Image> inspect(byte[] body) {
        return inspect(body, Limits.DEFAULT);
    }

    /**
     * Reads an image's header and checks it against the given limits.
     *
     * @param body the image's bytes
     * @param limits what the image may measure
     * @return the image, or empty if it is not a JPEG or PNG, is truncated or malformed, has a zero side, or
     *     passes a limit
     */
    public static Optional<Image> inspect(byte[] body, Limits limits) {
        return header(body).filter(image -> fits(image, limits));
    }

    private static Optional<Image> header(byte[] body) {
        if (startsWith(body, PNG_SIGNATURE)) {
            return png(body);
        }
        return startsWith(body, JPEG_SIGNATURE) ? jpeg(body) : Optional.empty();
    }

    private static boolean fits(Image image, Limits limits) {
        return image.width() > 0 && image.height() > 0 && image.width() <= limits.maxSide()
            && image.height() <= limits.maxSide() && (long) image.width() * image.height() <= limits.maxPixels();
    }

    private static boolean startsWith(byte[] body, byte[] prefix) {
        return startsAt(body, 0, prefix);
    }

    private static boolean startsAt(byte[] body, int at, byte[] expected) {
        return Arrays.mismatch(body, at, Math.min(body.length, at + expected.length), expected, 0,
            expected.length) < 0;
    }

    private static Optional<Image> png(byte[] body) {
        if (body.length < PNG_IHDR_END || unsigned32(body, PNG_CHUNK_AT) != PNG_IHDR_LENGTH
            || !startsAt(body, PNG_CHUNK_AT + 4, PNG_IHDR)) {
            return Optional.empty();
        }
        // A side of 2^31 or more is kept as the largest int: no limit allows it, and it is a size, not a bad body.
        int width = (int) Math.min(unsigned32(body, PNG_CHUNK_AT + 8), Integer.MAX_VALUE);
        int height = (int) Math.min(unsigned32(body, PNG_CHUNK_AT + 12), Integer.MAX_VALUE);
        return Optional.of(new Image(PNG, width, height));
    }

    private static int unsigned8(byte[] body, int at) {
        return body[at] & OCTET;
    }

    private static int unsigned16(byte[] body, int at) {
        return (unsigned8(body, at) << OCTET_BITS) | unsigned8(body, at + 1);
    }

    private static long unsigned32(byte[] body, int at) {
        return ((long) unsigned16(body, at) << (2 * OCTET_BITS)) | unsigned16(body, at + 2);
    }

    /** Walks the segments after the start-of-image marker to the first start-of-frame marker. */
    private static Optional<Image> jpeg(byte[] body) {
        int at = 2;
        while (at + 1 < body.length) {
            if (unsigned8(body, at) != JPEG_MARKER) {
                return Optional.empty();
            }
            int marker = unsigned8(body, at + 1);
            if (marker == JPEG_MARKER) {
                at++;
            } else if (hasNoLength(marker)) {
                at += 2;
            } else if (isEndOfHeader(marker)) {
                return Optional.empty();
            } else if (isFrame(marker)) {
                return frame(body, at);
            } else {
                int next = skip(body, at);
                if (next == NO_SEGMENT) {
                    return Optional.empty();
                }
                at = next;
            }
        }
        return Optional.empty();
    }

    /** The offset after the length-prefixed segment at {@code at}, or {@code NO_SEGMENT} if it runs past the body. */
    private static int skip(byte[] body, int at) {
        if (at + 4 > body.length) {
            return NO_SEGMENT;
        }
        int length = unsigned16(body, at + 2);
        // A length of 0 or 1 lands on the length's own bytes (0x00, or 0x01), which are never a marker: refused next.
        return at + 2 + length > body.length ? NO_SEGMENT : at + 2 + length;
    }

    private static Optional<Image> frame(byte[] body, int at) {
        if (skip(body, at) == NO_SEGMENT || unsigned16(body, at + 2) < JPEG_SOF_MIN_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(new Image(JPEG, unsigned16(body, at + JPEG_SOF_WIDTH_AT),
            unsigned16(body, at + JPEG_SOF_HEIGHT_AT)));
    }

    private static boolean hasNoLength(int marker) {
        return marker == JPEG_TEM || marker == JPEG_SOI || marker >= JPEG_FIRST_RST && marker <= JPEG_LAST_RST;
    }

    /** The end of the image, the start of its data, or a byte stuffing that cannot occur before a frame. */
    private static boolean isEndOfHeader(int marker) {
        return marker == JPEG_EOI || marker == JPEG_SOS || marker == 0;
    }

    private static boolean isFrame(int marker) {
        return marker >= JPEG_FIRST_SOF && marker <= JPEG_LAST_SOF && marker != JPEG_DHT && marker != JPEG_JPG
            && marker != JPEG_DAC;
    }
}
