package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;

import ch.qos.logback.classic.Level;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPki;
import org.junit.jupiter.api.Test;

class LeafFailureLogTest {

    private static final String BRIDGE_ID = "0000000000000000";
    private static final String OTHER_ID = "feedfacefeedface";

    private final ManualClock clock = new ManualClock();

    private BridgeTrust trust(TestPki.Issued root) {
        return new BridgeTrust(BridgeSettings.of("192.0.2.1", BRIDGE_ID, null), clock, List.of(root.certificate()));
    }

    private static void reject(BridgeTrust trust, X509Certificate leaf) {
        try {
            trust.checkServerTrusted(new X509Certificate[] {leaf}, "ECDSA");
        } catch (CertificateException expected) {
            // The failure is what these tests provoke.
        }
    }

    @Test
    void aRejectedLeafIsLoggedOncePerDistinctKeyNotPerRetry() throws Exception {
        TestPki.Issued root = TestPki.root("Stand-in Root");
        TestPki.Issued stranger = TestPki.root("Stranger");
        TestPki.Issued first = TestPki.leaf(stranger, BRIDGE_ID, TestPki.LEAF_FROM, TestPki.LEAF_TO);
        TestPki.Issued second = TestPki.leaf(stranger, BRIDGE_ID, TestPki.LEAF_FROM, TestPki.LEAF_TO);
        BridgeTrust trust = trust(root);

        try (LogCapture logs = LogCapture.of(LeafFailureLog.class)) {
            reject(trust, first.certificate());
            reject(trust, first.certificate());
            reject(trust, first.certificate());
            assertThat(logs.events()).hasSize(1);
            reject(trust, second.certificate());

            assertThat(logs.events()).hasSize(2)
                .allSatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
            assertThat(logs.everything().get(0)).contains(SpkiPin.hashOf(first.certificate()))
                .contains("CN=Stranger");
            assertThat(logs.everything().get(1)).contains(SpkiPin.hashOf(second.certificate()));
        }
    }

    @Test
    void onlyTheMostRecentKeysAreRememberedSoALongRunningLogDoesNotGrow() throws Exception {
        TestPki.Issued root = TestPki.root("Stand-in Root");
        TestPki.Issued stranger = TestPki.root("Stranger");
        TestPki.Issued first = TestPki.leaf(stranger, BRIDGE_ID, TestPki.LEAF_FROM, TestPki.LEAF_TO);
        BridgeTrust trust = trust(root);

        try (LogCapture logs = LogCapture.of(LeafFailureLog.class)) {
            reject(trust, first.certificate());
            for (int other = 0; other < 16; other++) {
                reject(trust, TestPki.leaf(stranger, BRIDGE_ID, TestPki.LEAF_FROM, TestPki.LEAF_TO).certificate());
            }
            assertThat(logs.events()).hasSize(17);

            reject(trust, first.certificate());

            assertThat(logs.events()).hasSize(18);
            assertThat(logs.everything().get(17)).contains(SpkiPin.hashOf(first.certificate()));
        }
    }

    @Test
    void theLeafsSubjectIsNeverLogged() throws Exception {
        TestPki.Issued root = TestPki.root("Stand-in Root");
        TestPki.Issued stranger = TestPki.root("Stranger");
        TestPki.Issued leaf = TestPki.leaf(stranger, OTHER_ID, TestPki.LEAF_FROM, TestPki.LEAF_TO);

        try (LogCapture logs = LogCapture.of(LeafFailureLog.class)) {
            reject(trust(root), leaf.certificate());

            assertThat(logs.everything()).hasSize(1).allSatisfy(line -> assertThat(line).doesNotContain(OTHER_ID));
        }
    }

    @Test
    void aSelfSignedLeafIsLoggedAsSelfSignedBecauseItsIssuerIsItsSubject() throws Exception {
        TestPki.Issued root = TestPki.root("Stand-in Root");
        TestPki.Issued selfSigned = TestPki.selfSignedLeaf(OTHER_ID);

        try (LogCapture logs = LogCapture.of(LeafFailureLog.class)) {
            reject(trust(root), selfSigned.certificate());

            assertThat(logs.everything()).hasSize(1).allSatisfy(line -> assertThat(line)
                .contains("self-signed").doesNotContain(OTHER_ID).contains(SpkiPin.hashOf(selfSigned.certificate())));
        }
    }

    @Test
    void aLeafThatIsAcceptedIsNotLogged() throws Exception {
        TestPki.Issued root = TestPki.root("Stand-in Root");
        TestPki.Issued leaf = TestPki.leaf(root, BRIDGE_ID, TestPki.LEAF_FROM, TestPki.LEAF_TO);

        try (LogCapture logs = LogCapture.of(LeafFailureLog.class)) {
            trust(root).checkServerTrusted(new X509Certificate[] {leaf.certificate()}, "ECDSA");

            assertThat(logs.events()).isEmpty();
        }
    }
}
