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
 * reply is ever logged.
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
        String[] lines = text.split("\r?\n");
        // A datagram of nothing but line endings splits to no lines at all: it has no status line, so no claim.
        if (lines.length == 0 || !lines[0].startsWith("HTTP/1.1 200")) {
            return Optional.empty();
        }
        Optional<InetSocketAddress> location = location(header(lines, "location"), source, policy);
        Optional<PlayerId> id = playerId(header(lines, "usn"));
        String household = header(lines, "x-rincon-household");
        if (location.isEmpty() || id.isEmpty() || household == null || !HOUSEHOLD.matcher(household).matches()) {
            return Optional.empty();
        }
        return Optional.of(new Found(id.get(), household, location.get()));
    }

    private static Optional<InetSocketAddress> location(String value, InetAddress source,
                                                        SpeakerEndpointPolicy policy) {
        if (value == null) {
            return Optional.empty();
        }
        Matcher matcher = LOCATION.matcher(value);
        if (!matcher.matches() || !matcher.group(1).equals(source.getHostAddress())) {
            return Optional.empty();
        }
        int port = Integer.parseInt(matcher.group(2));
        if (port > MAX_PORT) {
            return Optional.empty();
        }
        InetSocketAddress address = new InetSocketAddress(source, port);
        return policy.accepts(address) ? Optional.of(address) : Optional.empty();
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
