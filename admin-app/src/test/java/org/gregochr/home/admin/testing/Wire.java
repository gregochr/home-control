package org.gregochr.home.admin.testing;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * One request and its answer on a raw loopback socket, so a test sees every header value exactly as the server wrote
 * it, repeats included, and the body bytes.
 */
public final class Wire {

    /**
     * One answer as read off the socket.
     *
     * @param status the status
     * @param headers the headers by name (case-insensitive), each with all its values
     * @param body the body, as long as {@code Content-Length} said; empty when there was none
     */
    public record Answer(int status, Map<String, List<String>> headers, byte[] body) {

        /**
         * Gives every value of a header.
         *
         * @param name the header's name
         * @return its values, empty when the header is absent
         */
        public List<String> all(String name) {
            return headers.getOrDefault(name, List.of());
        }
    }

    private Wire() {
    }

    /**
     * Sends one request with {@code Connection: close} and reads the answer.
     *
     * @param port the port on loopback
     * @param method the method
     * @param target the request target: path and query
     * @param extraHeaders further header lines, each ending in a CRLF
     * @return the answer
     * @throws IOException if the socket fails
     */
    public static Answer send(int port, String method, String target, String extraHeaders) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            String head = method + " " + target + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n" + extraHeaders
                + "Content-Length: 0\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            return read(socket.getInputStream(), "HEAD".equals(method));
        }
    }

    private static Answer read(InputStream in, boolean headOnly) throws IOException {
        int status = Integer.parseInt(line(in).split(" ")[1]);
        Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String line = line(in); !line.isEmpty(); line = line(in)) {
            int colon = line.indexOf(':');
            headers.computeIfAbsent(line.substring(0, colon), key -> new ArrayList<>())
                .add(line.substring(colon + 1).trim());
        }
        List<String> length = headers.getOrDefault("Content-Length", List.of());
        byte[] body = headOnly || length.isEmpty() ? new byte[0] : in.readNBytes(Integer.parseInt(length.getFirst()));
        // The request said Connection: close, so the server closes the socket once the whole request is finished, its
        // access log and every filter after the body included. Reading to the end is what waits for that.
        byte[] rest = in.readAllBytes();
        if (rest.length > 0) {
            throw new IOException("The server sent more than its Content-Length said");
        }
        return new Answer(status, headers, body);
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int next = in.read(); next != '\n' && next != -1; next = in.read()) {
            if (next != '\r') {
                bytes.write(next);
            }
        }
        return bytes.toString(StandardCharsets.ISO_8859_1);
    }
}
