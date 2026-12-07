package org.gregochr.home.sonos.upnp.link;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Optional;

/**
 * Chooses the address speakers send events to (STEP-4, "The local address"). It is pure: the route to a target is
 * a seam, which production fills with a UDP {@code connect()} and tests with a fake.
 *
 * <p>An {@code advertise-ip} is used whatever its range. Otherwise the route's source address is used, unless it is
 * one that is never reachable from a speaker on the LAN: loopback, {@code 0.0.0.0}, Docker bridges
 * ({@code 172.16.0.0/12}), Tailscale ({@code 100.64.0.0/10}), link-local, or any IPv6 address.
 */
public final class LocalAddress {

    private static final int OCTET_MASK = 0xFF;
    private static final int DOCKER_FIRST = 172;
    private static final int DOCKER_SECOND_FIRST = 16;
    private static final int DOCKER_SECOND_LAST = 31;
    private static final int TAILSCALE_FIRST = 100;
    private static final int TAILSCALE_SECOND_FIRST = 64;
    private static final int TAILSCALE_SECOND_LAST = 127;
    private static final byte[] SSDP_GROUP = {(byte) 239, (byte) 255, (byte) 255, (byte) 250};

    /** Finds the source address a UDP socket would use to reach a target. */
    @FunctionalInterface
    public interface Route {

        /**
         * Finds the local address used to reach a target.
         *
         * @param target the address to reach
         * @return the source address, or empty if there is no route
         */
        Optional<InetAddress> sourceFor(InetAddress target);
    }

    /**
     * The result of a choice.
     *
     * @param address the address to advertise, or null when none is acceptable
     * @param reason why it was chosen or refused; safe to log, and it never holds a speaker's address
     */
    public record Choice(InetAddress address, String reason) {

        /**
         * Tells whether eventing can work.
         *
         * @return true if an address was chosen
         */
        public boolean accepted() {
            return address != null;
        }
    }

    private LocalAddress() {
    }

    /**
     * Chooses the advertise address.
     *
     * @param advertiseIp the configured {@code advertise-ip}, if any
     * @param knownSpeaker a speaker whose route to use, if one is known
     * @param route finds the source address for a target
     * @return the choice
     */
    public static Choice choose(Optional<InetAddress> advertiseIp, Optional<InetAddress> knownSpeaker, Route route) {
        if (advertiseIp.isPresent()) {
            return new Choice(advertiseIp.get(), "advertise-ip is set");
        }
        InetAddress target = knownSpeaker.orElseGet(LocalAddress::ssdpGroup);
        Optional<InetAddress> source = route.sourceFor(target);
        if (source.isEmpty()) {
            return new Choice(null, "there is no route to a speaker");
        }
        String refusal = refusal(source.get());
        if (refusal != null) {
            return new Choice(null, "the route's address is " + refusal);
        }
        return new Choice(source.get(), knownSpeaker.isPresent() ? "the route to a known speaker"
            : "the route to the SSDP group");
    }

    private static InetAddress ssdpGroup() {
        try {
            return InetAddress.getByAddress(SSDP_GROUP);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("A four-byte address is always valid", e);
        }
    }

    private static String refusal(InetAddress address) {
        if (!(address instanceof Inet4Address)) {
            return "not IPv4 (v1 is IPv4 only)";
        }
        if (address.isLoopbackAddress()) {
            return "loopback";
        }
        if (address.isAnyLocalAddress()) {
            return "0.0.0.0";
        }
        if (address.isLinkLocalAddress()) {
            return "link-local";
        }
        return privateRange(address.getAddress());
    }

    private static String privateRange(byte[] octets) {
        int first = octets[0] & OCTET_MASK;
        int second = octets[1] & OCTET_MASK;
        if (first == DOCKER_FIRST && second >= DOCKER_SECOND_FIRST && second <= DOCKER_SECOND_LAST) {
            return "in 172.16.0.0/12 (a Docker bridge)";
        }
        if (first == TAILSCALE_FIRST && second >= TAILSCALE_SECOND_FIRST && second <= TAILSCALE_SECOND_LAST) {
            return "in 100.64.0.0/10 (Tailscale)";
        }
        return null;
    }
}
