package org.gregochr.home.platform.core.bind;

import java.net.Inet4Address;
import java.net.InetAddress;

/**
 * Keeps an app with no login on the loopback interface (ADR-0022, narrowed 2026-12-11; STEP-8 decision 4; shared
 * since STEP-13 13b.0). The only thing between such an app and the LAN is where it listens. These checks each fail
 * startup:
 *
 * <ul>
 *   <li>{@link #checkConfigured}: {@code server.address} is a non-blank IP literal, parsed and never resolved, that is
 *       a loopback address (any address in 127/8, or {@code ::1}); and if {@code management.server.port} is set and
 *       differs from the server port, {@code management.server.address} is set and passes the same check;
 *   <li>{@link #checkBound}: the address a server actually bound is loopback. An environment override that binds
 *       every interface (a blank {@code SERVER_ADDRESS=}, say) is caught by the first, anything that slips past it by
 *       this one.
 *   <li>{@link #checkLogging}: nothing is turned on that would write a request line or a response header to a log.
 * </ul>
 *
 * <p>Nothing here runs by itself: an app asks for it through the starter's listeners.
 *
 * <p>A message names the property, never a value.
 */
public final class BindCheck {

    private BindCheck() {
    }

    /**
     * Checks the configured addresses and ports.
     *
     * @param serverAddress {@code server.address}, null if unset
     * @param serverPort {@code server.port}, null if unset
     * @param managementPort {@code management.server.port}, null or blank if unset
     * @param managementAddress {@code management.server.address}, null or blank if unset
     * @throws IllegalStateException naming the property that breaks a rule
     */
    public static void checkConfigured(String serverAddress, String serverPort, String managementPort,
            String managementAddress) {
        requireLoopbackLiteral("server.address", serverAddress);
        if (hasSeparateManagementServer(serverPort, managementPort)) {
            requireLoopbackLiteral("management.server.address", managementAddress);
        }
    }

    /**
     * Refuses two settings that would write an art id to a log: the Tomcat access log, whose default pattern prints
     * the request line with its query, and the JDK HTTP client's log, which prints the {@code ETag} of the art next to
     * the request. The art relay's id travels in the query (STEP-8 8d), and an identifier must never be logged.
     *
     * @param accessLogEnabled {@code server.tomcat.accesslog.enabled} as Spring binds it ({@code on}, {@code yes},
     *     {@code 1} and {@code true} are all true), false if unset
     * @param httpClientLog the system property {@code jdk.httpclient.HttpClient.log}, null if unset
     * @param httpClientDebug the system property {@code jdk.internal.httpclient.debug}, null if unset
     * @throws IllegalStateException naming the setting that breaks the rule
     */
    public static void checkLogging(boolean accessLogEnabled, String httpClientLog, String httpClientDebug) {
        if (accessLogEnabled) {
            throw new IllegalStateException("server.tomcat.accesslog.enabled must not be true: the access log would "
                + "write the art ids in the request lines");
        }
        if (httpClientLog != null) {
            throw new IllegalStateException("The system property jdk.httpclient.HttpClient.log must not be set: it "
                + "would write the art ids the service sends back");
        }
        if (httpClientDebug != null) {
            throw new IllegalStateException("The system property jdk.internal.httpclient.debug must not be set: it "
                + "would write the art ids the service sends back");
        }
    }

    /**
     * Checks the address a server bound.
     *
     * @param bound the address the server's connector listens on; null means every interface
     * @throws IllegalStateException if it is not a loopback address
     */
    public static void checkBound(InetAddress bound) {
        if (bound == null || !bound.isLoopbackAddress()) {
            throw new IllegalStateException("A server of this app listens on an address that is not loopback: the app "
                + "has no login and must be reached through tailscale serve or an SSH tunnel");
        }
    }

    /**
     * Says whether Boot starts a second server for management: when {@code management.server.port} is set, is not
     * negative (which turns management off) and is not the server's own port. Port 0 means a random port, so two
     * zeros are two servers, as in Boot. A port that is not a number is treated as a second server, to fail closed.
     */
    private static boolean hasSeparateManagementServer(String serverPort, String managementPort) {
        if (managementPort == null || managementPort.isBlank()) {
            return false;
        }
        try {
            int management = Integer.parseInt(managementPort.trim());
            if (management < 0) {
                return false;
            }
            return management == 0 || serverPort == null || Integer.parseInt(serverPort.trim()) != management;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    private static void requireLoopbackLiteral(String property, String address) {
        String problem = property + " must be a loopback IP address (127.0.0.1 or ::1), written as a number: the app "
            + "has no login and listens on this machine only";
        if (address == null) {
            throw new IllegalStateException(problem);
        }
        InetAddress parsed;
        try {
            parsed = InetAddress.ofLiteral(address);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(problem, e);
        }
        // An address that is not written the way it prints (127.1, 0177.0.0.1) is refused: a loopback address is
        // accepted only in the form nobody can read two ways. IPv6 prints in a long form, so its text is not compared.
        boolean canonical = !(parsed instanceof Inet4Address) || parsed.getHostAddress().equals(address);
        if (!parsed.isLoopbackAddress() || !canonical) {
            throw new IllegalStateException(problem);
        }
    }
}
