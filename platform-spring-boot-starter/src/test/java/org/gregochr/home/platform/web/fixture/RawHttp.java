package org.gregochr.home.platform.web.fixture;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A raw HTTP exchange over a socket, for requests the JDK client refuses to send (a chosen Host, an absolute-form
 * request line, HTTP/1.0, a chunked body of any media type). The server closes the connection after one response.
 */
public final class RawHttp {

    private static final int CHUNK = 4096;

    /**
     * What came back.
     *
     * @param status the status code
     * @param text the whole response, head and body as received
     */
    public record Response(int status, String text) {
    }

    private RawHttp() {
    }

    /**
     * Sends a request and reads the response to the end.
     *
     * @param port the server's port on the loopback address
     * @param head the request line and headers, each ending in CRLF, without the blank line
     * @param body the bytes after the blank line, already framed if the request is chunked
     * @return the response
     * @throws IOException if the connection fails
     */
    public static Response send(int port, String head, byte[] body) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            OutputStream out = socket.getOutputStream();
            out.write((head + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(body);
            out.flush();
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            socket.getInputStream().transferTo(received);
            String text = received.toString(StandardCharsets.UTF_8);
            return new Response(Integer.parseInt(text.substring(text.indexOf(' ') + 1).substring(0, 3)), text);
        }
    }

    /**
     * Frames bytes as a chunked body, in chunks of 4 KB.
     *
     * @param data the content
     * @return the chunks and the terminating chunk
     */
    public static byte[] chunked(byte[] data) {
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        for (int offset = 0; offset < data.length; offset += CHUNK) {
            int length = Math.min(CHUNK, data.length - offset);
            framed.writeBytes((Integer.toHexString(length) + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            framed.write(data, offset, length);
            framed.writeBytes("\r\n".getBytes(StandardCharsets.ISO_8859_1));
        }
        framed.writeBytes("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
        return framed.toByteArray();
    }
}
