package org.gregochr.home.sonos.relay;

import java.util.Arrays;

/**
 * Finds where a new connection's replay carries on from the audio already held (docs/STEP-11.md 3.4). The tail of
 * the history is looked for in the new data; while it matches in more than one place, in the history or in the data
 * (digital silence), it is extended backwards until the match is unique. It does no I/O.
 */
final class JoinFinder {

    /** The tail compared at first: about 1.3 s at 48 kbit/s. */
    static final int TAIL = 8_192;

    private final byte[] history;
    private byte[] needle;
    private int[] fallback;
    private int matched;
    private int searched;

    /** Creates a finder over the audio held. The array must not change afterwards. */
    JoinFinder(byte[] history) {
        this.history = history;
        use(Math.min(TAIL, history.length));
        // The match at the very end of the history is the tail itself; any other makes it ambiguous.
        while (needle.length < history.length && search(history, history.length - 1).count() > 0) {
            use(longer());
        }
        restart();
    }

    /**
     * Finds the join in the new data, looking only at what was added since the last call.
     *
     * @param data the new connection's audio so far; what was there at the last call is unchanged
     * @param end how much of it is filled
     * @return the offset in the data of the first byte not yet held, or -1 if there is no unique match
     */
    int find(byte[] data, int end) {
        if (history.length == 0) {
            return -1;
        }
        Matches found = search(data, end);
        while (found.count() > 1 && needle.length < history.length) {
            use(longer());
            found = search(data, end);
        }
        return found.count() == 1 ? found.firstEnd() : -1;
    }

    private void use(int length) {
        needle = Arrays.copyOfRange(history, history.length - length, history.length);
        fallback = fallback(needle);
        restart();
    }

    private void restart() {
        matched = 0;
        searched = 0;
    }

    private int longer() {
        return Math.min(history.length, needle.length + TAIL);
    }

    private record Matches(int count, int firstEnd) {
    }

    /** Counts the places, at most two, where the needle ends in the part of {@code [0, end)} not yet searched. */
    private Matches search(byte[] data, int end) {
        int count = 0;
        int first = -1;
        while (searched < end && count < 2) {
            matched = step(needle, fallback, matched, data[searched]);
            searched++;
            if (matched == needle.length) {
                count++;
                first = first < 0 ? searched : first;
                matched = fallback[matched - 1];
            }
        }
        return new Matches(count, first);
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
