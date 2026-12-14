package org.gregochr.home.sonos.upnp;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The host itself and its links (ADR-0032): an outside name must never lead the service to its own addresses or to
 * anything on a link it is attached to. With ISP IPv6 the server, the router, the speakers and the NAS all have
 * global addresses, so being "public" is not enough: a hostile name could otherwise make the service open a
 * connection into the LAN.
 *
 * <p>An address is refused if it is any address of an interface, or inside the prefix of any address of an
 * interface, IPv4 and IPv6. The interface list is a seam, read afresh on every question, so a fake can stand in.
 */
public final class LocalAddresses {

    /**
     * One address of an interface and the length of its prefix.
     *
     * @param address the address
     * @param prefixLength the prefix length of its link
     */
    public record Link(InetAddress address, int prefixLength) {

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if the address is null
         */
        public Link {
            Objects.requireNonNull(address, "address");
        }
    }

    private final Supplier<List<Link>> links;

    /**
     * Creates the check.
     *
     * @param links the interface addresses now; a failure to read them makes every address refused
     */
    public LocalAddresses(Supplier<List<Link>> links) {
        this.links = Objects.requireNonNull(links, "links");
    }

    /**
     * Creates the check over the host's real interfaces.
     *
     * @return the check
     */
    public static LocalAddresses ofInterfaces() {
        return new LocalAddresses(() -> read(NetworkInterface::networkInterfaces));
    }

    /**
     * Tells whether an address is the host's own or on one of its links.
     *
     * @param address the address
     * @return true if it must not be connected to; also true if the interfaces cannot be read
     */
    public boolean refuses(InetAddress address) {
        List<Link> current;
        try {
            current = links.get();
        } catch (RuntimeException e) {
            // Fail closed: if the host cannot say what its own addresses are, nothing is safe to connect to.
            return true;
        }
        for (Link link : current) {
            if (link.address().equals(address) || new Cidr(link.address(), link.prefixLength()).contains(address)) {
                return true;
            }
        }
        return false;
    }

    /** Where the interfaces come from: the system in production, a stand-in that fails in a test. */
    @FunctionalInterface
    interface InterfaceSource {

        /**
         * Lists the interfaces.
         *
         * @return the interfaces
         * @throws SocketException if they cannot be read
         */
        Stream<NetworkInterface> list() throws SocketException;
    }

    static List<Link> read(InterfaceSource source) {
        try {
            return source.list().flatMap(each -> each.getInterfaceAddresses().stream())
                .map(assigned -> new Link(assigned.getAddress(), assigned.getNetworkPrefixLength())).toList();
        } catch (SocketException e) {
            throw new IllegalStateException("Cannot read the interfaces", e);
        }
    }
}
