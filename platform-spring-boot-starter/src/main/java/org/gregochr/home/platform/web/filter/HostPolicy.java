package org.gregochr.home.platform.web.filter;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Decides which {@code Host} header values a request may carry (docs/PLAN.md section 3.5). A page that rebinds its
 * own domain to a LAN address still sends that domain as {@code Host}, so allowing only IP literals,
 * {@code localhost} and configured names stops it reading state and events. The check does not track addresses, so
 * a DHCP change breaks nothing, and the port is ignored.
 */
final class HostPolicy {

    private static final String LOCALHOST = "localhost";
    private static final Pattern PORT = Pattern.compile("\\d{1,5}");
    private static final Pattern IPV4_PART = Pattern.compile("\\d{1,3}");
    private static final Pattern IPV6_CHARS = Pattern.compile("[0-9A-Fa-f:.]+");
    private static final int IPV4_PARTS = 4;
    private static final int MAX_OCTET = 255;

    private final Set<String> allowedNames;

    /**
     * Creates a policy.
     *
     * @param allowedNames host names allowed besides IP literals and {@code localhost}; case is ignored
     */
    HostPolicy(List<String> allowedNames) {
        this.allowedNames = allowedNames.stream().map(name -> withoutTrailingDot(name.toLowerCase(Locale.ROOT)))
            .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Tells whether a {@code Host} header value is acceptable.
     *
     * @param host the header value, such as {@code 192.168.1.5:8782}, {@code [::1]:8781} or {@code lounge.ts.net}
     * @return true for an IP literal, {@code localhost} or an allowed name
     */
    boolean allows(String host) {
        if (host.startsWith("[")) {
            int close = host.indexOf(']');
            return close > 0 && validPort(host.substring(close + 1)) && isIpv6(host.substring(1, close));
        }
        int colon = host.indexOf(':');
        if (colon != host.lastIndexOf(':')) {
            return false;
        }
        String name = colon < 0 ? host : host.substring(0, colon);
        String port = colon < 0 ? "" : host.substring(colon);
        return validPort(port) && isAllowedName(withoutTrailingDot(name.toLowerCase(Locale.ROOT)));
    }

    /** A fully qualified name may end in one dot ({@code localhost.}); it is the same host. */
    private static String withoutTrailingDot(String name) {
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }

    private boolean isAllowedName(String name) {
        return LOCALHOST.equals(name) || allowedNames.contains(name) || isIpv4(name);
    }

    /** An empty port is fine; otherwise it is a colon and up to five digits. */
    private static boolean validPort(String port) {
        return port.isEmpty() || port.startsWith(":") && PORT.matcher(port.substring(1)).matches();
    }

    private static boolean isIpv4(String name) {
        String[] parts = name.split("\\.", -1);
        if (parts.length != IPV4_PARTS) {
            return false;
        }
        for (String part : parts) {
            if (!IPV4_PART.matcher(part).matches() || Integer.parseInt(part) > MAX_OCTET) {
                return false;
            }
        }
        return true;
    }

    /**
     * Only text made of hex digits, colons and dots, with at least two colons, reaches the JDK parser. That makes
     * it a numeric IPv6 literal or an error, and never a DNS lookup.
     */
    private static boolean isIpv6(String name) {
        if (!IPV6_CHARS.matcher(name).matches() || name.chars().filter(c -> c == ':').count() < 2) {
            return false;
        }
        try {
            InetAddress.getByName(name);
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
