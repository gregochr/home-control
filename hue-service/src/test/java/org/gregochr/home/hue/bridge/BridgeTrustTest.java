package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPki;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BridgeTrustTest {

    private static final String BRIDGE_ID = "0000000000000000";

    private final ManualClock clock = new ManualClock();
    private TestPki.Issued root;
    private TestPki.Issued otherRoot;

    @BeforeEach
    void makeRoots() throws Exception {
        root = TestPki.root("Stand-in Root");
        otherRoot = TestPki.root("Another Root");
    }

    private BridgeTrust trust(String pin, TestPki.Issued anchor) {
        return new BridgeTrust(BridgeSettings.of("192.0.2.1", BRIDGE_ID, pin), clock, List.of(anchor.certificate()));
    }

    private TestPki.Issued leaf(TestPki.Issued issuer, String commonName) throws Exception {
        return TestPki.leaf(issuer, commonName, TestPki.LEAF_FROM, TestPki.LEAF_TO);
    }

    private static X509Certificate[] chain(TestPki.Issued... certificates) {
        return java.util.Arrays.stream(certificates).map(TestPki.Issued::certificate)
            .toArray(X509Certificate[]::new);
    }

    @Test
    void aStandInLeafVerifies() throws Exception {
        trust(null, root).checkServerTrusted(chain(leaf(root, BRIDGE_ID)), "ECDSA");
    }

    @Test
    void aLeafFromAnotherCaFails() throws Exception {
        X509Certificate[] chain = chain(leaf(otherRoot, BRIDGE_ID));

        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust(null, root).checkServerTrusted(chain, "ECDSA"))
            .withMessageContaining("did not verify");
    }

    @Test
    void theRightCaWithTheWrongCommonNameFails() throws Exception {
        X509Certificate[] chain = chain(leaf(root, "00000000000000aa"));

        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust(null, root).checkServerTrusted(chain, "ECDSA"))
            .withMessageContaining("configured bridge ID");
    }

    @Test
    void aCommonNameThatDiffersOnlyInCasePasses() throws Exception {
        trust(null, root).checkServerTrusted(chain(leaf(root, BRIDGE_ID.toUpperCase())), "ECDSA");
    }

    @Test
    void aLeafWithNoCommonNameFails() throws Exception {
        X509Certificate[] chain = chain(TestPki.organisationOnlyLeaf(root));

        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust(null, root).checkServerTrusted(chain, "ECDSA"))
            .withMessageContaining("no common name");
    }

    @Test
    void anExpiredLeafFailsByTheManualClock() throws Exception {
        Instant start = clock.instant();
        TestPki.Issued shortLived = TestPki.leaf(root, BRIDGE_ID, start.minus(Duration.ofDays(1)),
            start.plus(Duration.ofHours(1)));
        BridgeTrust trust = trust(null, root);
        trust.checkServerTrusted(chain(shortLived), "ECDSA");

        clock.advance(Duration.ofHours(2));

        X509Certificate[] chain = chain(shortLived);
        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkServerTrusted(chain, "ECDSA")).withMessageContaining("did not verify");
    }

    @Test
    void aLeafThatIsNotValidYetFails() throws Exception {
        Instant start = clock.instant();
        X509Certificate[] chain = chain(TestPki.leaf(root, BRIDGE_ID, start.plus(Duration.ofDays(1)),
            start.plus(Duration.ofDays(30))));

        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust(null, root).checkServerTrusted(chain, "ECDSA"));
    }

    @Test
    void aChainThroughAnIntermediateVerifiesIfItVerifies() throws Exception {
        TestPki.Issued intermediate = TestPki.intermediate(root, "Stand-in Intermediate");
        TestPki.Issued leaf = leaf(intermediate, BRIDGE_ID);

        trust(null, root).checkServerTrusted(chain(leaf, intermediate), "ECDSA");
    }

    @Test
    void aLeafThatNeedsAnIntermediateTheBridgeDidNotSendFails() throws Exception {
        TestPki.Issued intermediate = TestPki.intermediate(root, "Stand-in Intermediate");
        X509Certificate[] chain = chain(leaf(intermediate, BRIDGE_ID));

        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust(null, root).checkServerTrusted(chain, "ECDSA"));
    }

    @Test
    void aMatchingPinPassesEvenWithAnUnknownCaAndAnExpiredLeaf() throws Exception {
        Instant start = clock.instant();
        TestPki.Issued expired = TestPki.leaf(otherRoot, "any-name", start.minus(Duration.ofDays(30)),
            start.minus(Duration.ofDays(1)));

        trust(SpkiPin.hashOf(expired.certificate()), root).checkServerTrusted(chain(expired), "ECDSA");
    }

    @Test
    void aPinWithColonsInUpperCaseMatches() throws Exception {
        TestPki.Issued leaf = leaf(otherRoot, BRIDGE_ID);
        String hex = SpkiPin.hashOf(leaf.certificate());
        String formatted = String.join(":", hex.toUpperCase().split("(?<=\\G.{2})"));

        trust(formatted, root).checkServerTrusted(chain(leaf), "ECDSA");
    }

    @Test
    void aNonMatchingPinFailsEvenWithAGoodCa() throws Exception {
        TestPki.Issued good = leaf(root, BRIDGE_ID);
        TestPki.Issued someoneElse = leaf(root, BRIDGE_ID);
        X509Certificate[] chain = chain(good);

        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust(SpkiPin.hashOf(someoneElse.certificate()), root)
                .checkServerTrusted(chain, "ECDSA"))
            .withMessageContaining("hue.tls.pin-sha256");
    }

    @Test
    void aPinnedLeafKeepsWorkingWhenTheFirmwareReissuesTheCertificateWithTheSameKey() throws Exception {
        TestPki.Issued first = leaf(root, BRIDGE_ID);
        TestPki.Issued reissued = TestPki.leafWithKeys(otherRoot, "a-new-name", TestPki.LEAF_FROM, TestPki.LEAF_TO,
            first.keys());

        trust(SpkiPin.hashOf(first.certificate()), root).checkServerTrusted(chain(reissued), "ECDSA");
    }

    @Test
    void everyServerOverloadDoesTheSameThing() throws Exception {
        BridgeTrust trust = trust(null, root);
        X509Certificate[] good = chain(leaf(root, BRIDGE_ID));
        X509Certificate[] bad = chain(leaf(otherRoot, BRIDGE_ID));

        trust.checkServerTrusted(good, "ECDSA", (java.net.Socket) null);
        trust.checkServerTrusted(good, "ECDSA", (javax.net.ssl.SSLEngine) null);
        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkServerTrusted(bad, "ECDSA", (java.net.Socket) null));
        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkServerTrusted(bad, "ECDSA", (javax.net.ssl.SSLEngine) null));
    }

    @Test
    void noChainAtAllFails() {
        BridgeTrust trust = trust(null, root);

        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkServerTrusted(null, "ECDSA")).withMessageContaining("no certificate");
        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkServerTrusted(new X509Certificate[0], "ECDSA"))
            .withMessageContaining("no certificate");
    }

    @Test
    void clientCertificatesAreNeverAccepted() throws Exception {
        BridgeTrust trust = trust(null, root);
        X509Certificate[] chain = chain(leaf(root, BRIDGE_ID));

        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkClientTrusted(chain, "ECDSA"));
        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkClientTrusted(chain, "ECDSA", (java.net.Socket) null));
        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkClientTrusted(chain, "ECDSA", (javax.net.ssl.SSLEngine) null));
    }

    @Test
    void theAcceptedIssuersAreTheRootAndTheArrayIsACopy() {
        BridgeTrust trust = trust(null, root);

        X509Certificate[] issuers = trust.getAcceptedIssuers();
        issuers[0] = null;

        assertThat(trust.getAcceptedIssuers()).containsExactly(root.certificate());
    }

    @Test
    void theProductionConstructorTrustsOnlyTheBundledRoot() throws Exception {
        BridgeTrust trust = new BridgeTrust(BridgeSettings.of("192.0.2.1", BRIDGE_ID, null), clock);
        X509Certificate[] chain = chain(leaf(root, BRIDGE_ID));

        assertThat(trust.getAcceptedIssuers()).containsExactly(RootCertificate.bundled());
        assertThatExceptionOfType(CertificateException.class)
            .isThrownBy(() -> trust.checkServerTrusted(chain, "ECDSA"));
    }
}
