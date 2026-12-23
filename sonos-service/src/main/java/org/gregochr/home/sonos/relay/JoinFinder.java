package org.gregochr.home.sonos.relay;

import java.util.Arrays;

/**
 * Finds where a new connection's replay carries on from the audio already held (docs/STEP-11.md 3.4). The tail of
 * the history, extended until it is found nowhere else in it, is looked for in the new data. A place only counts if
 * everything before it agrees with the history too, so the answer does not depend on how the data was split into
 * reads. It does no I/O, and both the constructor and the searching take time in proportion to the bytes.
 */
final class JoinFinder {

    /** The tail compared at first: about 1.3 s at 48 kbit/s. */
    static final int TAIL = 8_192;

    private final byte[] history;
    /** The tail looked for; empty when the history only repeats itself, so that no place in it is the only one. */
    private final byte[] needle;
    private final int[] fallback;
    private int matched;
    private int searched;

    /** Creates a finder over the audio held. The array must not change afterwards. */
    JoinFinder(byte[] history) {
        this.history = history;
        this.needle = tail(history);
        this.fallback = fallback(needle);
    }

    /**
     * Finds the join in the new data, looking only at what was added since the last call.
     *
     * @param data the new connection's audio so far; what was there at the last call is unchanged
     * @param end how much of it is filled
     * @return the offset in the data of the first byte not yet held, or -1 if there is no match
     */
    int find(byte[] data, int end) {
        while (needle.length > 0 && searched < end) {
            matched = step(needle, fallback, matched, data[searched]);
            searched++;
            if (matched == needle.length) {
                matched = fallback[matched - 1];
                if (agrees(data, searched)) {
                    return searched;
                }
            }
        }
        return -1;
    }

    /** Whether the data before an offset is the history's, as far back as both go. */
    private boolean agrees(byte[] data, int at) {
        int overlap = Math.min(history.length, at);
        return Arrays.equals(data, at - overlap, at, history, history.length - overlap, history.length);
    }

    /**
     * The tail to look for: whole steps of {@link #TAIL} until it is longer than any other copy of the history's end.
     */
    private static byte[] tail(byte[] history) {
        int[] common = commonWithEnd(history);
        int repeated = 0;
        for (int back = 1; back < history.length; back++) {
            if (back <= history.length / 2 && common[back] == history.length - back) {
                return new byte[0];
            }
            repeated = Math.max(repeated, common[back]);
        }
        int length = (int) Math.min(history.length, (repeated / TAIL + 1L) * TAIL);
        return Arrays.copyOfRange(history, history.length - length, history.length);
    }

    /**
     * For each distance back from the end, how many bytes ending there are the same as those ending the history (the
     * Z-function of the history read backwards).
     */
    private static int[] commonWithEnd(byte[] history) {
        int last = history.length - 1;
        int[] common = new int[history.length];
        int left = 0;
        int right = 0;
        for (int back = 1; back <= last; back++) {
            int length = back < right ? Math.min(right - back, common[back - left]) : 0;
            while (back + length <= last && history[last - length] == history[last - back - length]) {
                length++;
            }
            common[back] = length;
            if (back + length > right) {
                left = back;
                right = back + length;
            }
        }
        return common;
    }

    private static int step(byte[] needle, int[] fallback, int matched, byte next) {
        int at = matched;
        while (at > 0 && needle[at] != next) {
            at = fallback[at - 1];
        }
        return needle[at] == next ? at + 1 : at;
    }

    private static int[] fallback(byte[] needle) {
        int[] table = new int[needle.length];
        for (int at = 1; at < needle.length; at++) {
            table[at] = step(needle, table, table[at - 1], needle[at]);
        }
        return table;
    }
}
