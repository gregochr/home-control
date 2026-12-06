package org.gregochr.home.hue.bridge;

import java.security.KeyStore;
import java.security.cert.Certificate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/** The server-side TLS context of the {@link FakeBridge}: it presents the given leaf certificate. */
final class FakeTls {

    private static final char[] PASSWORD = "fake-bridge".toCharArray();

    private FakeTls() {
    }

    static SSLContext serverContext(TestPki.Issued leaf) throws Exception {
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
