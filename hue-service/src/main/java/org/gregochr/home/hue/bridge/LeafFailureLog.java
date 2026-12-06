package org.gregochr.home.hue.bridge;

import java.security.cert.X509Certificate;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs a rejected leaf once per distinct key, not once per retry: its issuer and the SHA-256 of its public key,
 * which is what a pin needs. It never logs the subject, which holds the bridge's ID, so a self-signed leaf (whose
 * issuer is its subject) is logged as self-signed.
 */
final class LeafFailureLog {

    private static final Logger LOG = LoggerFactory.getLogger(LeafFailureLog.class);

    private final Set<String> reported = ConcurrentHashMap.newKeySet();

    void rejected(X509Certificate leaf) {
        String spki = SpkiPin.hashOf(leaf);
        if (reported.add(spki)) {
            String issuer = leaf.getIssuerX500Principal().equals(leaf.getSubjectX500Principal())
                ? "self-signed" : leaf.getIssuerX500Principal().getName();
            LOG.warn("The bridge's TLS certificate was rejected. Issuer: {}. Public key SHA-256 (for"
                + " hue.tls.pin-sha256): {}", issuer, spki);
        }
    }
}
