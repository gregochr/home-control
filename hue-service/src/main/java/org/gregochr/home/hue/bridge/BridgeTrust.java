package org.gregochr.home.hue.bridge;

import java.net.Socket;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.util.Collection;
import java.util.List;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * Decides whether the certificate the Hue bridge presents is the bridge (PLAN 6.5, STEP-3 "TLS").
 *
 * <p>With a pin configured, only the leaf's public key is checked. Otherwise the leaf must verify against the
 * bundled root and its common name must be the bridge's ID. There is no host name check, so connecting to the
 * bridge's IP address works without the JDK-wide switch that turns host name verification off: an
 * {@link X509ExtendedTrustManager} is not wrapped by JSSE, so the endpoint identification the HTTP client asks for
 * is ours to do, and the leaf has no subject alternative name to do it with.
 *
 * <p>Production code cannot add trust anchors; the package-private constructor takes them for tests.
 */
public final class BridgeTrust extends X509ExtendedTrustManager {

    private final LeafPolicy policy;
    private final X509Certificate[] roots;
    private final LeafFailureLog failures = new LeafFailureLog();

    /**
     * Creates the trust manager for the bundled root.
     *
     * @param settings the bridge's ID and optional pin
     * @param clock the clock the validity dates are checked against
     */
    public BridgeTrust(BridgeSettings settings, Clock clock) {
        this(settings, clock, List.of(RootCertificate.bundled()));
    }

    /**
     * Creates the trust manager for the bundled root, checking validity dates on the clock a {@link BridgeTime}
     * carries.
     *
     * @param settings the bridge's ID and optional pin
     * @param time the bridge client's time sources; only its wall clock is used, for certificate dates
     */
    public BridgeTrust(BridgeSettings settings, BridgeTime time) {
        this(settings, time.clock());
    }

    BridgeTrust(BridgeSettings settings, Clock clock, Collection<X509Certificate> anchors) {
        this.roots = anchors.toArray(new X509Certificate[0]);
        this.policy = settings.pin().<LeafPolicy>map(PinPolicy::new)
            .orElseGet(() -> new ChainPolicy(anchors, settings.bridgeId(), clock));
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        verify(chain);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
            throws CertificateException {
        verify(chain);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
            throws CertificateException {
        verify(chain);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        throw clientsNotAccepted();
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
            throws CertificateException {
        throw clientsNotAccepted();
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
            throws CertificateException {
        throw clientsNotAccepted();
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        return roots.clone();
    }

    private void verify(X509Certificate[] chain) throws CertificateException {
        if (chain == null || chain.length == 0) {
            throw new CertificateException("The bridge presented no certificate");
        }
        try {
            policy.check(chain);
        } catch (CertificateException e) {
            failures.rejected(chain[0]);
            throw e;
        }
    }

    private static CertificateException clientsNotAccepted() {
        return new CertificateException("This trust manager is for connecting to the bridge, not for serving");
    }
}
