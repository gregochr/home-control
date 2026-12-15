package org.gregochr.home.platform.core.testing;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.atomic.AtomicLong;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/**
 * Makes stand-in certificates at run time. They copy the shape of the real ones: EC P-256 and ecdsa-with-SHA256;
 * a root with critical basicConstraints CA:TRUE and critical keyUsage digitalSignature, keyCertSign and cRLSign;
 * a leaf with critical CA:FALSE, critical digitalSignature, serverAuth, both key identifiers, and no SAN unless it is
 * made with {@link #leafForName}. No key is
 * ever written to disk.
 */
public final class TestPki {

    /** The start of a root's validity. */
    public static final Instant ROOT_FROM = Instant.parse("2017-01-01T00:00:00Z");
    /** The end of a root's validity. */
    public static final Instant ROOT_TO = Instant.parse("2038-01-19T03:14:07Z");
    /** The start of a leaf's validity. */
    public static final Instant LEAF_FROM = Instant.parse("2026-01-01T00:00:00Z");
    /** The end of a leaf's validity. */
    public static final Instant LEAF_TO = Instant.parse("2038-01-19T03:14:07Z");

    private static final AtomicLong SERIALS = new AtomicLong(1000);

    /**
     * A certificate and its key pair.
     *
     * @param certificate the certificate
     * @param keys its keys
     */
    public record Issued(X509Certificate certificate, KeyPair keys) {
    }

    private TestPki() {
    }

    /**
     * A self-signed root.
     *
     * @param commonName its common name
     * @return the root
     * @throws Exception if generation fails
     */
    public static Issued root(String commonName) throws Exception {
        KeyPair keys = newKeys();
        X500Name name = new X500Name("CN=" + commonName);
        X509v3CertificateBuilder builder = builder(name, name, keys, ROOT_FROM, ROOT_TO);
        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(true));
        builder.addExtension(Extension.keyUsage, true,
            new KeyUsage(KeyUsage.digitalSignature | KeyUsage.keyCertSign | KeyUsage.cRLSign));
        builder.addExtension(Extension.subjectKeyIdentifier, false,
            new JcaX509ExtensionUtils().createSubjectKeyIdentifier(keys.getPublic()));
        return sign(builder, keys, keys);
    }

    /**
     * An intermediate CA signed by an issuer.
     *
     * @param issuer the issuer
     * @param commonName its common name
     * @return the intermediate
     * @throws Exception if generation fails
     */
    public static Issued intermediate(Issued issuer, String commonName) throws Exception {
        KeyPair keys = newKeys();
        X500Name subject = new X500Name("CN=" + commonName);
        X509v3CertificateBuilder builder = builder(name(issuer), subject, keys, ROOT_FROM, ROOT_TO);
        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(true));
        builder.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.keyCertSign | KeyUsage.cRLSign));
        JcaX509ExtensionUtils utils = new JcaX509ExtensionUtils();
        builder.addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(keys.getPublic()));
        builder.addExtension(Extension.authorityKeyIdentifier, false,
            utils.createAuthorityKeyIdentifier(issuer.certificate()));
        return sign(builder, issuer.keys(), keys);
    }

    /**
     * A leaf signed by an issuer, with no subject alternative name.
     *
     * @param issuer the issuer
     * @param commonName its common name
     * @param notBefore start of validity
     * @param notAfter end of validity
     * @return the leaf
     * @throws Exception if generation fails
     */
    public static Issued leaf(Issued issuer, String commonName, Instant notBefore, Instant notAfter) throws Exception {
        return leafWithKeys(issuer, commonName, notBefore, notAfter, newKeys());
    }

    /**
     * A leaf for given keys.
     *
     * @param issuer the issuer
     * @param commonName its common name
     * @param notBefore start of validity
     * @param notAfter end of validity
     * @param keys the leaf's keys
     * @return the leaf
     * @throws Exception if generation fails
     */
    public static Issued leafWithKeys(Issued issuer, String commonName, Instant notBefore, Instant notAfter,
            KeyPair keys) throws Exception {
        X509v3CertificateBuilder builder = builder(name(issuer), new X500Name("CN=" + commonName), keys,
            notBefore, notAfter);
        addLeafExtensions(builder, keys, issuer.certificate());
        return sign(builder, issuer.keys(), keys);
    }

    /**
     * A leaf whose subject has an organisation and no common name.
     *
     * @param issuer the issuer
     * @return the leaf
     * @throws Exception if generation fails
     */
    public static Issued organisationOnlyLeaf(Issued issuer) throws Exception {
        KeyPair keys = newKeys();
        X509v3CertificateBuilder builder = builder(name(issuer), new X500Name("O=Nobody"), keys, LEAF_FROM, LEAF_TO);
        addLeafExtensions(builder, keys, issuer.certificate());
        return sign(builder, issuer.keys(), keys);
    }

    /**
     * A leaf for a DNS name: its common name and its only subject alternative name, as a real server's are.
     *
     * @param issuer the issuer
     * @param dnsName the host name the certificate is valid for
     * @return the leaf
     * @throws Exception if generation fails
     */
    public static Issued leafForName(Issued issuer, String dnsName) throws Exception {
        KeyPair keys = newKeys();
        X509v3CertificateBuilder builder = builder(name(issuer), new X500Name("CN=" + dnsName), keys, LEAF_FROM,
            LEAF_TO);
        addLeafExtensions(builder, keys, issuer.certificate());
        builder.addExtension(Extension.subjectAlternativeName, false,
            new GeneralNames(new GeneralName(GeneralName.dNSName, dnsName)));
        return sign(builder, issuer.keys(), keys);
    }

    /**
     * A self-signed leaf.
     *
     * @param commonName its common name
     * @return the leaf
     * @throws Exception if generation fails
     */
    public static Issued selfSignedLeaf(String commonName) throws Exception {
        KeyPair keys = newKeys();
        X500Name name = new X500Name("CN=" + commonName);
        X509v3CertificateBuilder builder = builder(name, name, keys, LEAF_FROM, LEAF_TO);
        addLeafExtensions(builder, keys, null);
        return sign(builder, keys, keys);
    }

    /**
     * A new EC P-256 key pair.
     *
     * @return the keys
     * @throws Exception if generation fails
     */
    public static KeyPair newKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static void addLeafExtensions(X509v3CertificateBuilder builder, KeyPair keys, X509Certificate issuer)
            throws Exception {
        JcaX509ExtensionUtils utils = new JcaX509ExtensionUtils();
        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(false));
        builder.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature));
        builder.addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth));
        builder.addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(keys.getPublic()));
        if (issuer != null) {
            builder.addExtension(Extension.authorityKeyIdentifier, false, utils.createAuthorityKeyIdentifier(issuer));
        }
    }

    private static X500Name name(Issued issuer) {
        return new X500Name(issuer.certificate().getSubjectX500Principal().getName());
    }

    private static X509v3CertificateBuilder builder(X500Name issuer, X500Name subject, KeyPair subjectKeys,
            Instant notBefore, Instant notAfter) {
        return new JcaX509v3CertificateBuilder(issuer, BigInteger.valueOf(SERIALS.incrementAndGet()),
            Date.from(notBefore), Date.from(notAfter), subject, subjectKeys.getPublic());
    }

    private static Issued sign(X509v3CertificateBuilder builder, KeyPair signer, KeyPair subject) throws Exception {
        X509Certificate certificate = new JcaX509CertificateConverter().getCertificate(
            builder.build(new JcaContentSignerBuilder("SHA256withECDSA").build(signer.getPrivate())));
        return new Issued(certificate, subject);
    }
}
