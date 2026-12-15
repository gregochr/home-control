package org.gregochr.home.sonos.testing;

import java.util.Set;

/**
 * The only URL hosts, besides the documentation ones, that a test source (never a fixture file) may name. They are the
 * spellings an attacker would use to reach the host itself, a local device or a loopback address, and the refusal
 * tests for outside art must name them to prove each one is refused. They name no real host. The owner approved
 * exactly these five on 2026-12-15 (ADR-0032); every other spelling is still found.
 */
final class RefusalTestHosts {

    private static final Set<String> HOSTS = Set.of("localhost", "printer.local", "[::1]", "2130706433", "0x7f.0x1");

    private RefusalTestHosts() {
    }

    /**
     * Tells whether a URL host is one of the five.
     *
     * @param host the host as written, with no port
     * @return true if it is allowed in a test source
     */
    static boolean allows(String host) {
        return HOSTS.contains(host);
    }
}
