package org.gregochr.home.sonos.testing;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds IPv4 addresses for {@link SonosFixtureScanner}. A walk, not a pattern, because a pattern that tries every
 * start of a long run of dotted digits is super-linear.
 */
final class Ipv4Addresses {

    private static final int OCTETS = 4;
    private static final int OCTET_DIGITS = 3;

    private Ipv4Addresses() {
    }

    /**
     * Finds every IPv4 address: four dot-separated runs of one to three digits that no digit or dot comes before or
     * after. An address can only start at the first digit of a run of digits that no dot precedes, so each such
     * run is tried once, over at most fifteen characters.
     *
     * @param text the text to scan
     * @return the addresses, in order
     */
    static List<String> in(String text) {
        List<String> found = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            if (!isDigit(text.charAt(i))) {
                i++;
                continue;
            }
            int end = i > 0 && text.charAt(i - 1) == '.' ? -1 : addressEnd(text, i);
            if (end >= 0) {
                found.add(text.substring(i, end));
                i = end;
            } else {
                i = digitsEnd(text, i);
            }
        }
        return found;
    }

    /** The end of the address that starts at {@code from}, or -1 if four octets and a clean end do not follow. */
    private static int addressEnd(String text, int from) {
        int at = from;
        for (int octet = 1; octet <= OCTETS; octet++) {
            int end = digitsEnd(text, at);
            if (end == at || end - at > OCTET_DIGITS) {
                return -1;
            }
            at = end;
            if (octet < OCTETS) {
                if (at >= text.length() || text.charAt(at) != '.') {
                    return -1;
                }
                at++;
            }
        }
        return at < text.length() && text.charAt(at) == '.' ? -1 : at;
    }

    private static int digitsEnd(String text, int from) {
        int end = from;
        while (end < text.length() && isDigit(text.charAt(end))) {
            end++;
        }
        return end;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
