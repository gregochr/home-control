package org.gregochr.home.platform.core.media;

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

        /** The limits the platform applies: 3,000 pixels on a side and 12 megapixels. */
        public static final Limits DEFAULT = new Limits(3_000, 12_000_000L);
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

    private static final int OCTET = 0xFF;
    private static final int OCTET_BITS = 8;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final int PNG_CHUNK_AT = 8;
    private static final int PNG_IHDR_LENGTH = 13;
    private static final int PNG_IHDR_END = PNG_CHUNK_AT + 4 + 4 + PNG_IHDR_LENGTH;
    private static final byte[] PNG_IHDR = {'I', 'H', 'D', 'R'};
    private static final int JPEG_MARKER = 0xFF;
    private static final int JPEG_SOI = 0xD8;
    private static final int JPEG_FIRST_SOF = 0xC0;
    private static final int JPEG_LAST_SOF = 0xCF;
    private static final int JPEG_DHT = 0xC4;
    private static final int JPEG_JPG = 0xC8;
    private static final int JPEG_DAC = 0xCC;
    private static final int JPEG_TEM = 0x01;
    private static final int JPEG_FIRST_RST = 0xD0;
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
        if (contentType == null) {
            return Optional.empty();
        }
        int parameters = contentType.indexOf(';');
        String name = (parameters < 0 ? contentType : contentType.substring(0, parameters)).strip()
            .toLowerCase(Locale.ROOT);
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
        return isJpeg(body) ? jpeg(body) : Optional.empty();
    }

    private static boolean fits(Image image, Limits limits) {
        return image.width() > 0 && image.height() > 0 && image.width() <= limits.maxSide()
            && image.height() <= limits.maxSide() && (long) image.width() * image.height() <= limits.maxPixels();
    }

    private static boolean startsWith(byte[] body, byte[] prefix) {
        return startsAt(body, 0, prefix);
    }

    private static boolean startsAt(byte[] body, int at, byte[] expected) {
        if (body.length < at + expected.length) {
            return false;
        }
        for (int offset = 0; offset < expected.length; offset++) {
            if (body[at + offset] != expected[offset]) {
                return false;
            }
        }
        return true;
    }

    private static boolean isJpeg(byte[] body) {
        return body.length >= 3 && unsigned8(body, 0) == JPEG_MARKER && unsigned8(body, 1) == JPEG_SOI
            && unsigned8(body, 2) == JPEG_MARKER;
    }

    private static Optional<Image> png(byte[] body) {
        if (body.length < PNG_IHDR_END || unsigned32(body, PNG_CHUNK_AT) != PNG_IHDR_LENGTH
            || !startsAt(body, PNG_CHUNK_AT + 4, PNG_IHDR)) {
            return Optional.empty();
        }
        long width = unsigned32(body, PNG_CHUNK_AT + 8);
        long height = unsigned32(body, PNG_CHUNK_AT + 12);
        if (width > Integer.MAX_VALUE || height > Integer.MAX_VALUE) {
            return Optional.empty();
        }
        return Optional.of(new Image(PNG, (int) width, (int) height));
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
                if (next < 0) {
                    return Optional.empty();
                }
                at = next;
            }
        }
        return Optional.empty();
    }

    /** The offset after the length-prefixed segment at {@code at}, or -1 if its length runs past the body. */
    private static int skip(byte[] body, int at) {
        if (at + 4 > body.length) {
            return -1;
        }
        int length = unsigned16(body, at + 2);
        return length < 2 || at + 2 + length > body.length ? -1 : at + 2 + length;
    }

    private static Optional<Image> frame(byte[] body, int at) {
        if (skip(body, at) < 0 || unsigned16(body, at + 2) < JPEG_SOF_MIN_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(new Image(JPEG, unsigned16(body, at + JPEG_SOF_WIDTH_AT),
            unsigned16(body, at + JPEG_SOF_HEIGHT_AT)));
    }

    private static boolean hasNoLength(int marker) {
        return marker == JPEG_TEM || marker == JPEG_SOI || marker >= JPEG_FIRST_RST && marker < JPEG_EOI;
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
