package org.gregochr.home.history.store;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** A database file's own header, read as plain bytes, for when SQLite cannot be asked without changing the file. */
final class Header {

    private static final byte[] MAGIC = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    private static final int LENGTH = 100;
    private static final int PAGE_SIZE_AT = 16;
    private static final int APPLICATION_ID_AT = 68;
    /** A page size of 1 in the header stands for this. */
    private static final int LARGEST_PAGE = 65_536;

    private Header() {
    }

    /**
     * Whether the file may be the history's: it bears the history's mark, or it is at most one page without any mark,
     * as a kill while the file was first made leaves it.
     */
    static boolean mayBeOurs(Path file) throws StoreException {
        try {
            return ours(start(file), Files.size(file));
        } catch (IOException e) {
            throw new StoreException(Trouble.CANNOT_WRITE, "reading the file: " + e.getClass().getSimpleName());
        }
    }

    private static byte[] start(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(LENGTH);
        }
    }

    private static boolean ours(byte[] bytes, long size) {
        if (bytes.length == 0) {
            return true;
        }
        if (bytes.length < LENGTH || !Arrays.equals(bytes, 0, MAGIC.length, MAGIC, 0, MAGIC.length)) {
            return false;
        }
        ByteBuffer header = ByteBuffer.wrap(bytes);
        int id = header.getInt(APPLICATION_ID_AT);
        int page = Short.toUnsignedInt(header.getShort(PAGE_SIZE_AT));
        return id == Schema.APPLICATION_ID || id == 0 && size <= (page == 1 ? LARGEST_PAGE : page);
    }
}
