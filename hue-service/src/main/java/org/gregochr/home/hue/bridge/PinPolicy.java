package org.gregochr.home.hue.bridge;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

/** Accepts exactly the pinned public key. Nothing else is checked, validity dates included. */
final class PinPolicy implements LeafPolicy {

    private final SpkiPin pin;

    PinPolicy(SpkiPin pin) {
        this.pin = pin;
    }

    @Override
    public void check(X509Certificate[] chain) throws CertificateException {
        if (!pin.matches(chain[0])) {
            throw new CertificateException("The bridge's public key does not match hue.tls.pin-sha256");
        }
    }
}
