package org.gregochr.home.hue.bridge;

import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs a rejected leaf once per distinct key, not once per retry: its issuer and the SHA-256 of its public key,
 * which is what a pin needs. It never logs the subject, which holds the bridge's ID, so a self-signed leaf (whose
 * issuer is its subject) is logged as self-signed.
 */
final class LeafFailureLog {

    private static final Logger LOG = LoggerFactory.getLogger(LeafFailureLog.class);

    private static final int REMEMBERED = 16;

    /** The keys already logged, bounded so that a bridge that keeps changing its key cannot grow it. */
    private final Set<String> reported = Collections.newSetFromMap(Collections.synchronizedMap(
        new LinkedHashMap<String, Boolean>(REMEMBERED, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > REMEMBERED;
            }
        }));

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
