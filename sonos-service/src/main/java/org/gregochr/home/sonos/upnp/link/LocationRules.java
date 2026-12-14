package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.regex.Pattern;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/**
 * The checks every discovery claim passes, whatever carried it (SSDP or mDNS): the {@code LOCATION} must be
 * {@code http://<host>:<port>/xml/device_description.xml} ({@code <host>} a dotted-quad IPv4 literal, {@code <port>}
 * 1 to 5 digits, the scheme and path exactly as written), {@code <host>} must be the packet's own source address, and
 * the {@link SpeakerEndpointPolicy} must accept the address and port. A failure is only the name of the check, so a
 * round can count why claims were dropped without keeping any of what they said: a bad {@code LOCATION} is named by
 * the first part that failed, in the order scheme, host, port form, path, and no value, length or fragment of it is
 * kept.
 */
final class LocationRules {

    /**
     * The check a {@code LOCATION} failed. Each name is also the name of the matching rejection of the SSDP and
     * mDNS searches, which map by name.
     */
    enum Failure {
        /** {@code LOCATION} absent or empty. */
        LOCATION_MISSING,
        /** {@code LOCATION} does not start with exactly {@code http://} (so {@code HTTP://}, {@code https://}). */
        LOCATION_SCHEME,
        /** The host is not a dotted-quad IPv4 literal (a name, a bracketed IPv6, a zone, empty). */
        LOCATION_HOST,
        /** There is no {@code :port}, or the port is not 1 to 5 digits. */
        LOCATION_PORT_FORM,
        /** The path is not exactly {@code /xml/device_description.xml}, or something follows it. */
        LOCATION_PATH,
        /** The host is not the packet's source. */
        SOURCE,
        /** The port is above 65535. */
        PORT,
        /** The address policy refused the address or the port. */
        ENDPOINT
    }

    /**
     * What checking a {@code LOCATION} gave: the speaker's address, or the one check it failed.
     *
     * @param address the speaker's address, or null if a check failed
     * @param failed the first check that failed, or null if none did
     */
    record Located(InetSocketAddress address, Failure failed) {

        @Override
        public String toString() {
            return "Located[" + (address == null ? failed : "accepted") + "]";
        }
    }

    private static final String SCHEME = "http://";
    private static final String PATH = "/xml/device_description.xml";
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    private static final Pattern PORT_DIGITS = Pattern.compile("\\d{1,5}");
    private static final Pattern HOUSEHOLD = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final int MAX_PORT = 65_535;

    private LocationRules() {
    }

    /**
     * Checks a {@code LOCATION} against the packet's source and the policy.
     *
     * @param value the {@code LOCATION} text, or null if there was none
     * @param source the address the packet came from
     * @param policy which addresses and ports a speaker may have
     * @return the address, or the first check that failed
     */
    static Located locate(String value, InetAddress source, SpeakerEndpointPolicy policy) {
        Failure malformed = malformed(value);
        if (malformed != null) {
            return new Located(null, malformed);
        }
        String authority = value.substring(SCHEME.length(), authorityEnd(value));
        int colon = authority.indexOf(':');
        if (!authority.substring(0, colon).equals(source.getHostAddress())) {
            return new Located(null, Failure.SOURCE);
        }
        int port = Integer.parseInt(authority.substring(colon + 1));
        if (port > MAX_PORT) {
            return new Located(null, Failure.PORT);
        }
        InetSocketAddress address = new InetSocketAddress(source, port);
        return policy.accepts(address) ? new Located(address, null) : new Located(null, Failure.ENDPOINT);
    }

    /**
     * Tells whether a household id has the form a speaker's is allowed to have.
     *
     * @param household the id a packet claimed, or null
     * @return true if it is 1 to 64 letters, digits, underscores, dots or hyphens
     */
    static boolean validHousehold(String household) {
        return household != null && HOUSEHOLD.matcher(household).matches();
    }

    /** Names the first part of a {@code LOCATION} that is not well formed, or null if the whole value is. */
    private static Failure malformed(String value) {
        if (value == null || value.isEmpty()) {
            return Failure.LOCATION_MISSING;
        }
        if (!value.startsWith(SCHEME)) {
            return Failure.LOCATION_SCHEME;
        }
        int end = authorityEnd(value);
        String authority = value.substring(SCHEME.length(), end);
        int colon = authority.indexOf(':');
        if (!IPV4.matcher(colon < 0 ? authority : authority.substring(0, colon)).matches()) {
            return Failure.LOCATION_HOST;
        }
        if (colon < 0 || !PORT_DIGITS.matcher(authority.substring(colon + 1)).matches()) {
            return Failure.LOCATION_PORT_FORM;
        }
        return value.substring(end).equals(PATH) ? null : Failure.LOCATION_PATH;
    }

    /** Where the authority of a {@code http://} value ends: at the first {@code /}, {@code ?} or {@code #}. */
    private static int authorityEnd(String value) {
        for (int i = SCHEME.length(); i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                return i;
            }
        }
        return value.length();
    }
}
