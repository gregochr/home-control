package org.gregochr.home.admin.testing;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

/** Images made at test time, so none is committed: real one-pixel pictures, and headers that only claim a size. */
public final class Pictures {

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    private Pictures() {
    }

    /**
     * A real JPEG of one pixel.
     *
     * @return the bytes
     */
    public static byte[] jpeg() {
        return encode("jpg");
    }

    /**
     * A real PNG of one pixel.
     *
     * @return the bytes
     */
    public static byte[] png() {
        return encode("png");
    }

    /**
     * A real JPEG of one pixel followed by padding, so the body is a given size and still starts as a JPEG.
     *
     * @param size the whole size in bytes; not less than the JPEG itself
     * @return the bytes
     */
    public static byte[] jpegOfSize(int size) {
        byte[] picture = jpeg();
        byte[] padded = new byte[Math.max(size, picture.length)];
        System.arraycopy(picture, 0, padded, 0, picture.length);
        return padded;
    }

    /**
     * A PNG header that claims a size: only the header is real, and no pixels follow.
     *
     * @param width the claimed width
     * @param height the claimed height
     * @return the bytes
     */
    public static byte[] pngClaiming(int width, int height) {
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

    private static byte[] encode(String format) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), format, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static void u32(ByteArrayOutputStream out, int value) {
        out.write(value >>> 24);
        out.write(value >>> 16);
        out.write(value >>> 8);
        out.write(value);
    }
}
