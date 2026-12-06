package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

/** The bundled root is the one Signify's legacy {@code root-bridge}, and a swapped file fails the build. */
class RootCertificateTest {

    private static final String FINGERPRINT = "F0BD8E6509E82F774D63BC009D5388C969FE3DCF7D6D541D6351B72B898D8ACF";

    @Test
    void theBundledRootHasThePinnedFingerprint() throws Exception {
        X509Certificate root = RootCertificate.bundled();

        byte[] digest = MessageDigest.getInstance("SHA-256").digest(root.getEncoded());

        assertThat(HexFormat.of().withUpperCase().formatHex(digest)).isEqualTo(FINGERPRINT);
    }

    @Test
    void theBundledRootIsTheLegacyRootBridgeValidTo2038() throws Exception {
        X509Certificate root = RootCertificate.bundled();

        assertThat(root.getSubjectX500Principal().getName()).contains("CN=root-bridge").contains("O=Philips Hue");
        assertThat(root.getSigAlgName()).isEqualToIgnoringCase("SHA256withECDSA");
        assertThat(root.getNotAfter()).isEqualTo(Date.from(Instant.parse("2038-01-19T03:14:07Z")));
        assertThat(root.getBasicConstraints()).isGreaterThanOrEqualTo(0);
    }
}
