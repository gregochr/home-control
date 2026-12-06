package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

/** The paths that a healthy JDK and a healthy bundle never take, reached through the package-private seams. */
class CornerCasesTest {

    @Test
    void aMissingListBecomesAnEmptyOne() {
        assertThat(Copies.<String>list(null)).isEmpty();
    }

    @Test
    void aListIsCopiedAndSoCannotChangeUnderTheRecord() {
        List<String> source = new ArrayList<>(List.of("a"));

        List<String> copy = Copies.list(source);
        source.add("b");

        assertThat(copy).containsExactly("a");
        assertThatThrownBy(() -> copy.add("c")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void anUnknownDigestAlgorithmIsAnIllegalStateNotACheckedException() {
        assertThatThrownBy(() -> SpkiPin.digestHex("NoSuchDigest", new byte[0]))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("NoSuchDigest");
    }

    @Test
    void aMissingRootResourceIsReported() {
        assertThatThrownBy(() -> RootCertificate.load("/hue/ca/absent.pem"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("missing");
    }

    @Test
    void aRootResourceThatIsNotACertificateIsReported() {
        assertThatThrownBy(() -> RootCertificate.load("/hue/fixtures/resources.json"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("cannot be read");
    }

    @Test
    void anUnknownTlsProtocolIsAnIllegalStateNotACheckedException() {
        BridgeTrust trust = new BridgeTrust(BridgeSettings.of("192.0.2.10", "001788fffe123456", null),
            new ManualClock());

        assertThatThrownBy(() -> BridgeHttpClients.sslContext(trust, "NoSuchProtocol"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("TLS context");
    }

    @Test
    void theCommonNameIsFoundWhateverItsPositionOrCase() throws Exception {
        assertThat(ChainPolicy.commonNameOf("O=Org,cn=bridge")).isEqualTo("bridge");
    }

    @Test
    void aSubjectWithoutACommonNameIsRefused() {
        assertThatThrownBy(() -> ChainPolicy.commonNameOf("O=Org"))
            .isInstanceOf(CertificateException.class)
            .hasMessageContaining("no common name");
    }

    @Test
    void aSubjectThatCannotBeParsedIsRefused() {
        assertThatThrownBy(() -> ChainPolicy.commonNameOf("not a name"))
            .isInstanceOf(CertificateException.class)
            .hasMessageContaining("unreadable");
    }
}
