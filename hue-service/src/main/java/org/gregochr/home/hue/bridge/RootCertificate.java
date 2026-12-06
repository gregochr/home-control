package org.gregochr.home.hue.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/** The root the bridge's certificate chains to: Signify's legacy {@code root-bridge}, bundled with the service. */
final class RootCertificate {

    /** The classpath location of the bundled root. */
    static final String RESOURCE = "/hue/ca/root-bridge.pem";

    private RootCertificate() {
    }

    static X509Certificate bundled() {
        return load(RESOURCE);
    }

    static X509Certificate load(String resource) {
        try (InputStream in = RootCertificate.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("The bundled Hue root certificate is missing: " + resource);
            }
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        } catch (IOException | CertificateException e) {
            throw new IllegalStateException("The bundled Hue root certificate cannot be read", e);
        }
    }
}
