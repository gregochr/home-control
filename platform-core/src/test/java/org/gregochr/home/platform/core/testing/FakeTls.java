package org.gregochr.home.platform.core.testing;

import java.security.KeyStore;
import java.security.cert.Certificate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/** The server-side TLS context of a fake TLS server: it presents the given leaf certificate. */
public final class FakeTls {

    private static final char[] PASSWORD = "fake-bridge".toCharArray();

    private FakeTls() {
    }

    /**
     * Builds a server context.
     *
     * @param leaf the certificate (and key) to present
     * @return the context
     * @throws Exception if the key store cannot be built
     */
    public static SSLContext serverContext(TestPki.Issued leaf) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry("bridge", leaf.keys().getPrivate(), PASSWORD, new Certificate[] {leaf.certificate()});
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, PASSWORD);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        return context;
    }
}
