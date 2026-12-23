package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.net.ssl.SSLContext;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.UnsuitableException;
import org.gregochr.home.sonos.relay.Upstream;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.AfterEach;

/** Loopback hosts and a relay client that reaches them through public-looking names. */
abstract class StationClientHarness {

    static final InetAddress PUBLIC = Ip.v4(93, 184, 216, 34);
    static final String SECRET = "sEcReT";
    static final String HEAD = "HTTP/1.1 200 OK\r\nContent-Type: audio/aac\r\n\r\n";

    protected final List<AutoCloseable> closing = new ArrayList<>();
    protected final List<String> looked = new CopyOnWriteArrayList<>();
    protected final List<Integer> ports = new CopyOnWriteArrayList<>();
    protected final List<InetAddress> pinned = new CopyOnWriteArrayList<>();

    @AfterEach
    void stop() throws Exception {
        for (AutoCloseable each : closing) {
            each.close();
        }
    }

    <T extends AutoCloseable> T closed(T value) {
        closing.add(value);
        return value;
    }

    ScriptedHost host(ScriptedHost.Script script) throws IOException {
        return closed(new ScriptedHost(script));
    }

    /**
     * A client whose names resolve to a public address (or a private one for {@code inside.example.com}) and whose
     * connections go to loopback, at the port that the given one stands for.
     */
    StreamingUpstream client(SSLContext tls, java.util.function.IntUnaryOperator actual) {
        return closed(new StreamingUpstream(lookups(), port -> {
            ports.add(port);
            OutsideTlsChannel real = new OutsideTlsChannel(tls, actual.applyAsInt(port));
            return new OutsideChannel() {
                @Override
                public Socket connect(InetAddress address, Duration timeout) throws IOException {
                    pinned.add(address);
                    return real.connect(InetAddress.getLoopbackAddress(), timeout);
                }

                @Override
                public Socket secure(Socket connected, OutsideHost name) throws IOException {
                    return real.secure(connected, name);
                }
            };
        }));
    }

    OutsideLookups lookups() {
        return new OutsideLookups(name -> {
            looked.add(name);
            if (name.startsWith("unknown.")) {
                throw new UnknownHostException(name);
            }
            return new InetAddress[] {name.startsWith("inside.") ? Ip.v4(192, 168, 1, 9) : PUBLIC};
        }, new LocalAddresses(List::of));
    }

    StreamingUpstream client(ScriptedHost server) throws Exception {
        return client(SSLContext.getDefault(), port -> server.port());
    }

    static Upstream.Stream open(StreamingUpstream client, String url) throws IOException {
        return client.open(new StationAddress(url), Deadline.after(Ticker.system(), TestPatience.SOCKET));
    }

    static String body(Upstream.Stream stream) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] block = new byte[64];
        for (int count = stream.read(block, TestPatience.SOCKET); count >= 0;
                count = stream.read(block, TestPatience.SOCKET)) {
            body.write(block, 0, count);
        }
        return body.toString(StandardCharsets.US_ASCII);
    }

    static void assertNothingSecret(Throwable thrown) {
        for (Throwable each = thrown; each != null; each = each.getCause()) {
            assertThat(String.valueOf(each)).doesNotContain(SECRET, "example.com", "93.184");
        }
    }

    static Throwable assertRefused(StreamingUpstream client, String url) {
        Throwable thrown = catchThrowable(() -> open(client, url));
        assertThat(thrown).isInstanceOf(IOException.class);
        assertNothingSecret(thrown);
        return thrown;
    }

    /** Refused for good: nothing to retry, and no message that could hold anything. */
    static void assertUnsuitable(StreamingUpstream client, String url) {
        Throwable thrown = assertRefused(client, url);
        assertThat(thrown).isInstanceOf(UnsuitableException.class).hasNoCause();
        assertThat(thrown.getMessage()).isNull();
    }

    static void assertRetryable(StreamingUpstream client, String url) {
        assertThat(assertRefused(client, url)).isNotInstanceOf(UnsuitableException.class);
    }
}
