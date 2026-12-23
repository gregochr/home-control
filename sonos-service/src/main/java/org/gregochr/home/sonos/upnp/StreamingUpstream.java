package org.gregochr.home.sonos.upnp;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import javax.net.ssl.SSLContext;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.UnsuitableException;
import org.gregochr.home.sonos.relay.Upstream;

/**
 * The relay's way to a station, under ADR-0032's address rules (docs/STEP-11.md section 4): the name is resolved on
 * its own lookup pool, every address judged, the connection pinned to the checked one with no proxy, TLS layered on
 * as {@link OutsideTlsChannel} does, at most one redirect (checked again from scratch, never to plain
 * {@code http}) and a bounded response head. The request is HTTP/1.0, so the audio is never chunked. Nothing of the
 * address or of what the host said is logged or put into an exception.
 */
public final class StreamingUpstream implements Upstream, AutoCloseable {

    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);

    private final OutsideLookups lookups;
    private final IntFunction<OutsideChannel> channels;

    /**
     * Creates the client.
     *
     * @param lookups its own lookups, closed with it
     * @param channels how to reach a port
     */
    StreamingUpstream(OutsideLookups lookups, IntFunction<OutsideChannel> channels) {
        this.lookups = Objects.requireNonNull(lookups, "lookups");
        this.channels = Objects.requireNonNull(channels, "channels");
    }

    /**
     * Creates the production client: the system resolver, the host's own interfaces and the JDK's trust store.
     *
     * @return the client
     * @throws GeneralSecurityException if the trust store cannot be loaded
     * @throws IllegalStateException if a JDK setting lets a certificate cause a fetch (ADR-0032)
     */
    public static StreamingUpstream production() throws GeneralSecurityException {
        if (!OutsideTlsChannel.certificateFetchesAreOff()) {
            throw new IllegalStateException("A JDK setting lets a certificate cause a fetch");
        }
        SSLContext context = OutsideTlsChannel.defaultContext();
        return new StreamingUpstream(OutsideLookups.production(), port -> new OutsideTlsChannel(context, port));
    }

    @Override
    public Stream open(StationAddress address, Deadline deadline) throws IOException {
        StationUrl url = StationUrl.parse(address.url());
        StationStream stream = request(url, deadline);
        if (!redirect(stream)) {
            return stream;
        }
        String location = stream.location();
        stream.close();
        if (location == null) {
            throw new IOException("A redirect without a place to go");
        }
        StationStream followed = request(url.redirected(location), deadline);
        if (redirect(followed)) {
            followed.close();
            throw new IOException("A second redirect");
        }
        return followed;
    }

    @Override
    public void close() {
        lookups.close();
    }

    private static boolean redirect(StationStream stream) {
        return REDIRECTS.contains(stream.status());
    }

    private StationStream request(StationUrl url, Deadline deadline) throws IOException {
        if (!(lookups.lookup(url.host(), deadline) instanceof OutsideLookups.Lookup.Pinned pinned)) {
            throw new IOException("The station's name was refused or not answered");
        }
        try {
            return connect(url, pinned.address(), deadline);
        } catch (UnsuitableException e) {
            throw e;
        } catch (IOException e) {
            // A socket's or a certificate's message can name the host.
            throw new IOException("The station could not be opened: " + e.getClass().getSimpleName());
        }
    }

    private StationStream connect(StationUrl url, InetAddress address, Deadline deadline) throws IOException {
        OutsideChannel channel = channels.apply(url.port());
        Socket plain = channel.connect(address, left(deadline));
        CountDownLatch done = closeAt(plain, deadline);
        boolean opened = false;
        try {
            plain.setSoTimeout((int) Math.clamp(left(deadline).toMillis(), 1, Integer.MAX_VALUE));
            Socket talking = url.tls() ? channel.secure(plain, url.host()) : plain;
            talking.getOutputStream().write(("GET " + url.target() + " HTTP/1.0\r\nHost: " + url.authority()
                + "\r\nUser-Agent: home-control\r\nAccept: */*\r\nAccept-Encoding: identity\r\n"
                + "Icy-MetaData: 1\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            talking.getOutputStream().flush();
            InputStream in = new BufferedInputStream(talking.getInputStream());
            StationStream stream = new StationStream(plain, talking, in, StationHead.read(in));
            opened = true;
            return stream;
        } finally {
            done.countDown();
            if (!opened) {
                StationStream.close(plain);
            }
        }
    }

    private static Duration left(Deadline deadline) throws IOException {
        Duration left = deadline.remaining();
        if (!left.isPositive()) {
            throw new IOException("Out of time");
        }
        return left;
    }

    /**
     * Closes the socket at the deadline unless the latch is counted down first: a socket timeout alone does not stop
     * a handshake or a head that arrives a byte at a time.
     */
    private static CountDownLatch closeAt(Socket socket, Deadline deadline) {
        CountDownLatch done = new CountDownLatch(1);
        Thread.ofVirtual().name("relay-open-deadline").start(() -> {
            try {
                if (!done.await(deadline.remainingNanos(), TimeUnit.NANOSECONDS)) {
                    StationStream.close(socket);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        return done;
    }
}
