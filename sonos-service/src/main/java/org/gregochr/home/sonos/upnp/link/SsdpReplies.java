package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/**
 * Reads an SSDP reply (PLAN 5.2). A reply is accepted only if its {@code LOCATION} is
 * {@code http://<host>:<port>/xml/device_description.xml} ({@code <host>} a dotted-quad IPv4 literal, {@code <port>}
 * 1 to 5 digits, the scheme and path exactly as written), {@code <host>} is the datagram's own source address, and
 * the {@link SpeakerEndpointPolicy} accepts the address and port. Anything else is dropped; nothing in a dropped
 * reply is ever logged. A dropped reply is given a {@link Rejection}, which is only the name of the check it failed,
 * so a round can count why replies were dropped without keeping any of what they said. A bad {@code LOCATION} is
 * named by the first part that failed, in the order scheme, host, port form, path; no value, length or fragment of it
 * is kept.
 */
public final class SsdpReplies {

    /**
     * A reply that passed the checks. It is only a claim until a TCP {@code GetHouseholdID} confirms it.
     *
     * @param id the player's id, from {@code USN}
     * @param household the household it claims, from {@code X-RINCON-HOUSEHOLD}
     * @param address the speaker's address, from {@code LOCATION}
     */
    public record Found(PlayerId id, String household, InetSocketAddress address) {

        @Override
        public String toString() {
            return "Found[household=" + HouseholdIds.hashed(household) + "]";
        }
    }

    /** Why a reply was dropped: a name for a count, never any part of the reply. */
    public enum Rejection {
        /** No status line, or not a 200. */
        STATUS,
        /** {@code LOCATION} absent or empty. */
        LOCATION_MISSING,
        /** {@code LOCATION} does not start with exactly {@code http://} (so {@code HTTP://}, {@code https://}, junk). */
        LOCATION_SCHEME,
        /** The {@code LOCATION} host is not a dotted-quad IPv4 literal (a name, a bracketed IPv6, a zone, empty). */
        LOCATION_HOST,
        /** The {@code LOCATION} has no {@code :port}, or the port is not 1 to 5 digits. */
        LOCATION_PORT_FORM,
        /** The {@code LOCATION} path is not exactly {@code /xml/device_description.xml}, or something follows it. */
        LOCATION_PATH,
        /** {@code LOCATION} names a host other than the datagram's source. */
        SOURCE,
        /** The {@code LOCATION} port is above 65535. */
        PORT,
        /** The address policy refused the address or the port. */
        ENDPOINT,
        /** {@code USN} missing or not a RINCON player. */
        USN,
        /** {@code X-RINCON-HOUSEHOLD} missing or malformed. */
        HOUSEHOLD,
        /** The reply made the parser throw. */
        UNREADABLE
    }

    /** What reading a reply gave: the claim, or the one reason it was dropped. */
    public sealed interface Outcome {

        /**
         * A reply that passed.
         *
         * @param found the claim
         */
        record Accepted(Found found) implements Outcome {
        }

        /**
         * A reply that was dropped.
         *
         * @param reason the first check it failed
         */
        record Rejected(Rejection reason) implements Outcome {
        }
    }

    private record Located(InetSocketAddress address, Rejection failed) {
    }

    private static final String SCHEME = "http://";
    private static final String PATH = "/xml/device_description.xml";
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    private static final Pattern PORT_DIGITS = Pattern.compile("\\d{1,5}");
    private static final Pattern HOUSEHOLD = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final Pattern USN = Pattern.compile("uuid:(RINCON_[0-9A-Za-z]{1,40})::.*");
    private static final int MAX_PORT = 65_535;

    private SsdpReplies() {
    }

    /**
     * Reads a reply.
     *
     * @param text the datagram
     * @param source the address the datagram came from
     * @param policy which addresses and ports a speaker may have
     * @return what the reply claims, or empty if any check failed
     */
    public static Optional<Found> parse(String text, InetAddress source, SpeakerEndpointPolicy policy) {
        return read(text, source, policy) instanceof Outcome.Accepted accepted ? Optional.of(accepted.found())
            : Optional.empty();
    }

    /**
     * Reads a reply and says why it was dropped, if it was. The reason is only a name: nothing of the reply goes
     * into it.
     *
     * @param text the datagram
     * @param source the address the datagram came from
     * @param policy which addresses and ports a speaker may have
     * @return the claim, or the first check that failed
     */
    public static Outcome read(String text, InetAddress source, SpeakerEndpointPolicy policy) {
        String[] lines = text.split("\r?\n");
        // A datagram of nothing but line endings splits to no lines at all: it has no status line, so no claim.
        if (lines.length == 0 || !lines[0].startsWith("HTTP/1.1 200")) {
            return new Outcome.Rejected(Rejection.STATUS);
        }
        Located location = location(header(lines, "location"), source, policy);
        if (location.address() == null) {
            return new Outcome.Rejected(location.failed());
        }
        Optional<PlayerId> id = playerId(header(lines, "usn"));
        if (id.isEmpty()) {
            return new Outcome.Rejected(Rejection.USN);
        }
        String household = header(lines, "x-rincon-household");
        if (household == null || !HOUSEHOLD.matcher(household).matches()) {
            return new Outcome.Rejected(Rejection.HOUSEHOLD);
        }
        return new Outcome.Accepted(new Found(id.get(), household, location.address()));
    }

    private static Located location(String value, InetAddress source, SpeakerEndpointPolicy policy) {
        Rejection malformed = malformed(value);
        if (malformed != null) {
            return new Located(null, malformed);
        }
        String authority = value.substring(SCHEME.length(), authorityEnd(value));
        int colon = authority.indexOf(':');
        if (!authority.substring(0, colon).equals(source.getHostAddress())) {
            return new Located(null, Rejection.SOURCE);
        }
        int port = Integer.parseInt(authority.substring(colon + 1));
        if (port > MAX_PORT) {
            return new Located(null, Rejection.PORT);
        }
        InetSocketAddress address = new InetSocketAddress(source, port);
        return policy.accepts(address) ? new Located(address, null) : new Located(null, Rejection.ENDPOINT);
    }

    /**
     * Names the first part of a {@code LOCATION} that is not {@code http://<dotted quad>:<1-5 digits>/xml/...}, or
     * null if the whole value is well formed. Only the name of a check leaves here, never any of the value.
     */
    private static Rejection malformed(String value) {
        if (value == null || value.isEmpty()) {
            return Rejection.LOCATION_MISSING;
        }
        if (!value.startsWith(SCHEME)) {
            return Rejection.LOCATION_SCHEME;
        }
        int end = authorityEnd(value);
        String authority = value.substring(SCHEME.length(), end);
        int colon = authority.indexOf(':');
        if (!IPV4.matcher(colon < 0 ? authority : authority.substring(0, colon)).matches()) {
            return Rejection.LOCATION_HOST;
        }
        if (colon < 0 || !PORT_DIGITS.matcher(authority.substring(colon + 1)).matches()) {
            return Rejection.LOCATION_PORT_FORM;
        }
        return value.substring(end).equals(PATH) ? null : Rejection.LOCATION_PATH;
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

    private static Optional<PlayerId> playerId(String usn) {
        if (usn == null) {
            return Optional.empty();
        }
        Matcher matcher = USN.matcher(usn);
        return matcher.matches() ? PlayerId.parse(matcher.group(1)) : Optional.empty();
    }

    private static String header(String[] lines, String name) {
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0 && lines[i].substring(0, colon).strip().toLowerCase(Locale.ROOT).equals(name)) {
                return lines[i].substring(colon + 1).strip();
            }
        }
        return null;
    }
}
