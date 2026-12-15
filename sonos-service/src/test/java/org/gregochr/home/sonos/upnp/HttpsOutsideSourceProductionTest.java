package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;

import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/**
 * The production wiring (ADR-0032): the bean the service runs with is built from the system resolver, the host's real
 * interfaces, the TLS channel on port 443 over the JDK's default trust store, and the certificate-fetch switches off,
 * so no test seam can reach production.
 */
class HttpsOutsideSourceProductionTest {

    @Test
    void theProductionSourceResolvesWithTheSystemResolverAndJudgesAgainstTheHostsOwnInterfaces()
        throws GeneralSecurityException, UnknownHostException {
        try (HttpsOutsideSource production = HttpsOutsideSource.production()) {
            InetAddress[] literal = production.lookups().resolver().resolve(Ip.v4(8, 8, 8, 8).getHostAddress());

            assertThat(literal).containsExactly(Ip.v4(8, 8, 8, 8));
            assertThat(production.lookups().local().refuses(InetAddress.getLoopbackAddress()))
                .as("the loopback address is one of the host's own").isTrue();
            assertThat(production.lookups().local().refuses(Ip.v4(8, 8, 8, 8)))
                .as("a public address is neither the host's own nor on one of its links").isFalse();
        }
    }

    @Test
    void theProductionFetcherReachesHostsOverTlsOnPort443() throws GeneralSecurityException {
        try (HttpsOutsideSource production = HttpsOutsideSource.production()) {
            OutsideChannel channel = production.fetcher().channel();

            assertThat(channel).isInstanceOf(OutsideTlsChannel.class);
            assertThat(((OutsideTlsChannel) channel).port()).isEqualTo(443);
        }
    }

    @Test
    void theJdkSettingsThatLetACertificateCauseAFetchAreOff() {
        assertThat(OutsideTlsChannel.certificateFetchesAreOff()).isTrue();
    }
}
