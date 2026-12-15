package org.gregochr.home.sonos.upnp;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.List;

/**
 * The pure rule for which addresses an outside art host may resolve to (ADR-0032): only public ones.
 *
 * <p>IPv4 is allowed unless it is in a refused range: this network, private, CGNAT and tailnet, loopback,
 * link-local, the documentation and benchmarking ranges, 6to4 relay, multicast and reserved (which holds the limited
 * broadcast address). IPv6 is allowed only inside {@code 2000::/3} and then not in the protocol-assignment,
 * documentation, 6to4 or other refused ranges. That leaves out loopback, unspecified, link-local, site-local, ULA,
 * multicast, discard and the NAT64, mapped and compatible forms, whatever IPv4 address they carry. The JDK usually
 * returns a {@code ::ffff:} answer as an {@link Inet4Address}, so the IPv4 rules judge it; one that comes back as an
 * {@code Inet6Address} with mapped bytes is outside {@code 2000::/3}, so it is refused as well.
 */
public final class PublicAddresses {

    private static final List<Cidr> REFUSED_V4 = List.of(
        Cidr.of("0.0.0.0/8"), Cidr.of("10.0.0.0/8"), Cidr.of("100.64.0.0/10"), Cidr.of("127.0.0.0/8"),
        Cidr.of("169.254.0.0/16"), Cidr.of("172.16.0.0/12"), Cidr.of("192.168.0.0/16"),
        Cidr.of("192.0.0.0/24"), Cidr.of("192.0.2.0/24"), Cidr.of("192.88.99.0/24"), Cidr.of("198.18.0.0/15"),
        Cidr.of("198.51.100.0/24"), Cidr.of("203.0.113.0/24"), Cidr.of("224.0.0.0/4"), Cidr.of("240.0.0.0/4"));
    private static final Cidr GLOBAL_V6 = Cidr.of("2000::/3");
    private static final List<Cidr> REFUSED_V6 = List.of(
        Cidr.of("2001::/23"), Cidr.of("2001:db8::/32"), Cidr.of("2002::/16"), Cidr.of("3fff::/20"),
        Cidr.of("5f00::/16"));

    private PublicAddresses() {
    }

    /**
     * Tells whether an address is a public one.
     *
     * @param address the address
     * @return true if the rules allow connecting to it
     */
    public static boolean isPublic(InetAddress address) {
        if (address instanceof Inet4Address) {
            return REFUSED_V4.stream().noneMatch(range -> range.contains(address));
        }
        return GLOBAL_V6.contains(address) && REFUSED_V6.stream().noneMatch(range -> range.contains(address));
    }
}
