package org.gregochr.home.sonos.testing;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Image headers built at test time, so no image file is committed. Only the header is real: no pixels follow. */
public final class Images {

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    private Images() {
    }

    /**
     * A PNG header.
     *
     * @param width the width
     * @param height the height
     * @param padding extra bytes after the header, to make the body a given size
     * @return the bytes
     */
    public static byte[] png(int width, int height, int padding) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(PNG_SIGNATURE);
        u32(out, 13);
        out.writeBytes("IHDR".getBytes(StandardCharsets.US_ASCII));
        u32(out, width);
        u32(out, height);
        out.writeBytes(new byte[] {8, 2, 0, 0, 0});
        u32(out, 0);
        out.writeBytes(new byte[padding]);
        return out.toByteArray();
    }

    /**
     * A small PNG.
     *
     * @param width the width
     * @param height the height
     * @return the bytes
     */
    public static byte[] png(int width, int height) {
        return png(width, height, 0);
    }

    /**
     * A JPEG header with a baseline start-of-frame.
     *
     * @param width the width
     * @param height the height
     * @param padding extra bytes after the header
     * @return the bytes
     */
    public static byte[] jpeg(int width, int height, int padding) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(0xD8);
        out.write(0xFF);
        out.write(0xE0);
        u16(out, 16);
        out.writeBytes(new byte[14]);
        out.write(0xFF);
        out.write(0xC0);
        u16(out, 17);
        out.write(8);
        u16(out, height);
        u16(out, width);
        out.writeBytes(new byte[10]);
        out.writeBytes(new byte[padding]);
        return out.toByteArray();
    }

    /**
     * A small JPEG.
     *
     * @param width the width
     * @param height the height
     * @return the bytes
     */
    public static byte[] jpeg(int width, int height) {
        return jpeg(width, height, 0);
    }

    private static void u16(ByteArrayOutputStream out, int value) {
        out.write(value >> 8);
        out.write(value);
    }

    private static void u32(ByteArrayOutputStream out, long value) {
        u16(out, (int) (value >> 16) & 0xFFFF);
        u16(out, (int) value & 0xFFFF);
    }
}
