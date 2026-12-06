package org.gregochr.home.hue.bridge;

import java.security.GeneralSecurityException;
import java.security.cert.CertPath;
import java.security.cert.CertPathValidator;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.PKIXParameters;
import java.security.cert.TrustAnchor;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.Set;
import java.util.stream.Collectors;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import javax.security.auth.x500.X500Principal;

/**
 * Verifies the leaf by PKIX against the bundled root, with revocation off and the time taken from the injected
 * clock, and then requires the leaf's common name to be the bridge's ID (the leaf has no subject alternative
 * name, so the common name is its only identity).
 */
final class ChainPolicy implements LeafPolicy {

    private final Set<TrustAnchor> anchors;
    private final String bridgeId;
    private final Clock clock;

    ChainPolicy(Collection<X509Certificate> roots, String bridgeId, Clock clock) {
        this.anchors = roots.stream().map(root -> new TrustAnchor(root, null)).collect(Collectors.toSet());
        this.bridgeId = bridgeId;
        this.clock = clock;
    }

    @Override
    public void check(X509Certificate[] chain) throws CertificateException {
        verifyPath(chain);
        if (!bridgeId.equalsIgnoreCase(commonName(chain[0]))) {
            throw new CertificateException("The bridge's certificate is not for the configured bridge ID");
        }
    }

    private void verifyPath(X509Certificate[] chain) throws CertificateException {
        try {
            PKIXParameters parameters = new PKIXParameters(anchors);
            parameters.setRevocationEnabled(false);
            parameters.setDate(Date.from(clock.instant()));
            CertPath path = CertificateFactory.getInstance("X.509").generateCertPath(Arrays.asList(chain));
            CertPathValidator.getInstance("PKIX").validate(path, parameters);
        } catch (GeneralSecurityException e) {
            // The cause is dropped on purpose: its message can quote the subject.
            throw new CertificateException("The bridge's certificate did not verify against the bundled root");
        }
    }

    private static String commonName(X509Certificate leaf) throws CertificateException {
        return commonNameOf(leaf.getSubjectX500Principal().getName(X500Principal.RFC2253));
    }

    static String commonNameOf(String distinguishedName) throws CertificateException {
        try {
            LdapName name = new LdapName(distinguishedName);
            for (Rdn rdn : name.getRdns()) {
                if ("CN".equalsIgnoreCase(rdn.getType())) {
                    return rdn.getValue().toString();
                }
            }
        } catch (InvalidNameException e) {
            // The platform renders an RFC 2253 name that LdapName parses, so only a test can reach this branch.
            throw new CertificateException("The bridge's certificate has an unreadable subject");
        }
        throw new CertificateException("The bridge's certificate has no common name");
    }
}
