package org.gregochr.home.sonos.testing;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A raw-socket HTTP client for tests of the NOTIFY listener, which the JDK client cannot imitate: it writes exactly
 * the bytes a test says (any method, a header trickle, a body that is promised and not sent) and reads the status
 * line and headers of the answer.
 */
public final class RawHttp implements AutoCloseable {

    private final Socket socket;
    private final OutputStream out;
    private final BufferedReader in;
    private final Map<String, String> headers = new HashMap<>();
    private int status;

    public RawHttp(int port) {
        try {
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            out = socket.getOutputStream();
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One NOTIFY with the given header lines (without line ends) and body bytes already counted by the caller. */
    public static String request(String method, String path, String... headerLines) {
        StringBuilder text = new StringBuilder(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        for (String line : headerLines) {
            text.append(line).append("\r\n");
        }
        return text.append("\r\n").toString();
    }

    public RawHttp send(String text) {
        try {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            return this;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads the status line and headers of the answer. */
    public int status() {
        try {
            String line = in.readLine();
            if (line == null) {
                return -1;
            }
            status = Integer.parseInt(line.split(" ")[1]);
            for (String header = in.readLine(); header != null && !header.isEmpty(); header = in.readLine()) {
                int colon = header.indexOf(':');
                headers.put(header.substring(0, colon).toLowerCase(Locale.ROOT), header.substring(colon + 1).strip());
            }
            return status;
        } catch (IOException e) {
            return -1;
        }
    }

    public Map<String, String> headers() {
        return Map.copyOf(headers);
    }

    /** True once the server has closed its end (a read returns the end of the stream). */
    public boolean closedByServer() {
        try {
            return in.read() == -1;
        } catch (IOException e) {
            return true;
        }
    }

    /** Closes with a zero linger time, so the peer sees a reset rather than an orderly close. */
    public void reset() {
        try {
            socket.setSoLinger(true, 0);
            socket.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
