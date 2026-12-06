package org.gregochr.home.hue.bridge;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

/** One way of deciding whether the certificate chain a bridge presented is the bridge. */
interface LeafPolicy {

    /**
     * Checks a chain.
     *
     * @param chain the chain the bridge sent, leaf first; never empty
     * @throws CertificateException if the chain is not accepted; the message must never hold the subject
     */
    void check(X509Certificate[] chain) throws CertificateException;
}
