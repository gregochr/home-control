package org.gregochr.home.sonos.upnp.link;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the numbers and names of one mDNS packet with every read bounds-checked. Anything out of range, or any name
 * that breaks a rule, ends the packet with a {@link PacketException}; nothing here allocates by a length or a count
 * that a packet states.
 *
 * <p>The name rules (RFC 1035 section 4.1.4, tightened): a label's two high bits are {@code 00} (a length, so at
 * most 63) or {@code 11} (a pointer), never {@code 01} or {@code 10}; a pointer must point strictly before the
 * lowest offset the name has begun reading at so far, and not into the 12-byte header, so every jump goes further
 * back and a loop is impossible; a name follows at most
 * {@value #MAX_POINTERS} pointers; and a name is at most {@value #MAX_NAME} bytes counted on its decompressed wire
 * form. The own bytes of a name (before its first pointer) must end inside the limit the caller gives, which is the
 * end of a record's data for a name inside it.
 */
final class DnsReader {

    /** The length of the fixed header. */
    static final int HEADER = 12;
    private static final int MAX_NAME = 255;
    private static final int MAX_POINTERS = 16;
    private static final int TYPE_MASK = 0xC0;
    private static final int POINTER = 0xC0;
    private static final int LABEL = 0x00;
    private static final int OFFSET_MASK = 0x3F;
    private static final int BYTE_MASK = 0xFF;
    private static final int BYTE_BITS = 8;
    private static final int WORD_BITS = 16;

    private final byte[] data;

    DnsReader(byte[] data) {
        this.data = data;
    }

    /** How many bytes the packet has. */
    int length() {
        return data.length;
    }

    /** One byte, 0 to 255. */
    int u8(int position) {
        require(position >= 0 && position < data.length);
        return data[position] & BYTE_MASK;
    }

    /** Two bytes, big-endian, 0 to 65535. */
    int u16(int position) {
        return u8(position) << BYTE_BITS | u8(position + 1);
    }

    /** Four bytes, big-endian, as an unsigned number. */
    long u32(int position) {
        return (long) u16(position) << WORD_BITS | u16(position + 2);
    }

    /**
     * Text of a range of bytes, one character per byte, so it can never fail to decode and never changes a byte.
     *
     * @param from the first byte
     * @param count how many bytes
     * @return the text
     */
    String text(int from, int count) {
        require(from >= 0 && count >= 0 && from + count <= data.length);
        return new String(data, from, count, StandardCharsets.ISO_8859_1);
    }

    /**
     * Reads a name.
     *
     * @param start where the name begins
     * @param limit the end of what the name's own bytes may use (the packet's end, or the end of a record's data)
     * @return the name, with the offset its own bytes end at
     * @throws PacketException if the name breaks a rule or runs past a limit
     */
    DnsName name(int start, int limit) {
        List<String> labels = new ArrayList<>();
        int end = walk(start, limit, labels);
        return new DnsName(labels, end);
    }

    /**
     * Checks a name by the same rules as {@link #name(int, int)} without building it, for the names nobody reads.
     *
     * @param start where the name begins
     * @param limit the end of what the name's own bytes may use
     * @return the offset its own bytes end at
     * @throws PacketException if the name breaks a rule or runs past a limit
     */
    int skipName(int start, int limit) {
        return walk(start, limit, null);
    }

    /** Walks a name, adding its labels to {@code labels} unless that is null, and gives where its own bytes end. */
    private int walk(int start, int limit, List<String> labels) {
        int position = start;
        int end = -1;
        int bound = limit;
        int wire = 1;
        int pointers = 0;
        int lowest = start;
        int first = byteBefore(position, bound);
        while (first != 0) {
            if ((first & TYPE_MASK) == POINTER) {
                pointers++;
                require(pointers <= MAX_POINTERS);
                end = end < 0 ? position + 2 : end;
                position = pointerTarget(position, bound, lowest);
                lowest = position;
                bound = data.length;
            } else {
                require((first & TYPE_MASK) == LABEL && position + 1 + first <= bound);
                wire += 1 + first;
                require(wire <= MAX_NAME);
                if (labels != null) {
                    labels.add(text(position + 1, first));
                }
                position += 1 + first;
            }
            first = byteBefore(position, bound);
        }
        return end < 0 ? position + 1 : end;
    }

    private int byteBefore(int position, int bound) {
        require(position >= 0 && position < bound);
        return data[position] & BYTE_MASK;
    }

    private int pointerTarget(int position, int bound, int lowest) {
        require(position + 2 <= bound);
        int target = (data[position] & OFFSET_MASK) << BYTE_BITS | u8(position + 1);
        require(target >= HEADER && target < lowest);
        return target;
    }

    /**
     * Ends the packet as malformed unless a condition holds.
     *
     * @param ok the condition
     * @throws PacketException if it does not hold
     */
    static void require(boolean ok) {
        if (!ok) {
            throw new PacketException(MdnsRejection.MALFORMED);
        }
    }
}
