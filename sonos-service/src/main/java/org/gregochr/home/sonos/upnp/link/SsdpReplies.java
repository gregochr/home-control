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
 * {@code http://<host>:<port>/xml/device_description.xml}, {@code <host>} is the datagram's own source address, and
 * the {@link SpeakerEndpointPolicy} accepts the address and port. Anything else is dropped; nothing in a dropped
 * reply is ever logged. A dropped reply is given a {@link Rejection}, which is only the name of the check it failed,
 * so a round can count why replies were dropped without keeping any of what they said.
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
        /** {@code LOCATION} missing or not {@code http://<ipv4>:<port>/xml/device_description.xml}. */
        LOCATION,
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

    private static final Pattern LOCATION = Pattern.compile(
        "http://(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}):(\\d{1,5})/xml/device_description\\.xml");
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
        Matcher matcher = value == null ? null : LOCATION.matcher(value);
        if (matcher == null || !matcher.matches()) {
            return new Located(null, Rejection.LOCATION);
        }
        if (!matcher.group(1).equals(source.getHostAddress())) {
            return new Located(null, Rejection.SOURCE);
        }
        int port = Integer.parseInt(matcher.group(2));
        if (port > MAX_PORT) {
            return new Located(null, Rejection.PORT);
        }
        InetSocketAddress address = new InetSocketAddress(source, port);
        return policy.accepts(address) ? new Located(address, null) : new Located(null, Rejection.ENDPOINT);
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
