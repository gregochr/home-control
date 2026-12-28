package org.gregochr.home.platform.client.testing;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.Pause;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * A stand-in for a device service's {@code GET /v1/events}, on {@code 127.0.0.1:0}. It speaks just enough HTTP/1.1
 * over a plain socket to serve a held-open chunked {@code text/event-stream}, to answer a status with
 * {@code Retry-After}, to hold the response headers, and to reset a connection for real. It records every request's
 * headers, and offers latches for "request N received" and "connection N open".
 *
 * <p>A test that needs the client to be gone calls {@link Connection#awaitClientGone()}, which reads the socket
 * until it sees the client's end of file (or a reset): it writes nothing, so a silent connection stays silent. The
 * server counts how many streams it held open at once ({@link #peakOpenStreams()}), judging each earlier stream by
 * that same read at the moment a new one opens, so a client that opens a second connection before it has closed the
 * first is caught however quickly it all happens. A plain socket, rather than the JDK's {@code HttpServer}, has no
 * response-time limit to race against.
 */
public final class FakeEventServer implements AutoCloseable {

    /** One request the server received: its request line and its headers, names in lower case. */
    public record Request(String line, Map<String, String> headers) {
    }

    /** What the server does with the next connection. */
    @FunctionalInterface
    public interface Reply {
        /** Serves the connection. */
        void serve(Socket socket, Connection connection) throws IOException, InterruptedException;
    }

    private static final int POLL_MILLIS = 5;
    private static final Duration POLL = Duration.ofMillis(5);
    private static final String CLOSE = "\0close";
    private static final String RESET = "\0reset";

    private final ServerSocket listener;
    private final BlockingQueue<Reply> script = new LinkedBlockingQueue<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final List<Connection> connections = new CopyOnWriteArrayList<>();
    private final Map<Integer, CountDownLatch> requestLatches = new ConcurrentHashMap<>();
    private final Map<Integer, CountDownLatch> connectionLatches = new ConcurrentHashMap<>();
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final Thread acceptor;
    private final AtomicInteger peak = new AtomicInteger();

    /** Starts listening. */
    public FakeEventServer() throws IOException {
        listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        acceptor = new Thread(this::accept, "fake-event-server");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    /** The URI of {@code /v1/events} on this server. */
    public URI eventsUri() {
        return URI.create("http://127.0.0.1:" + listener.getLocalPort() + "/v1/events");
    }

    /** Queues what the next connection gets. Connections after the script is used up get an open stream. */
    public void script(Reply... replies) {
        script.addAll(List.of(replies));
    }

    /** The most streams this server ever held open at the same moment, judged as the class comment says. */
    public int peakOpenStreams() {
        return peak.get();
    }

    /** The requests received so far, in order. */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** Blocks until request {@code n} (from 1) has been received, and returns it. */
    public Request awaitRequest(int n) throws InterruptedException {
        latch(requestLatches, n).await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        if (requests.size() < n) {
            throw new AssertionError("Request " + n + " never arrived; got " + requests.size());
        }
        return requests.get(n - 1);
    }

    /** Blocks until stream {@code n} (from 1) has had its headers sent, and returns it. */
    public Connection awaitConnection(int n) throws InterruptedException {
        latch(connectionLatches, n).await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        if (connections.size() < n) {
            throw new AssertionError("Stream " + n + " never opened; got " + connections.size());
        }
        return connections.get(n - 1);
    }

    private static CountDownLatch latch(Map<Integer, CountDownLatch> latches, int n) {
        return latches.computeIfAbsent(n, key -> new CountDownLatch(1));
    }

    @Override
    public void close() throws IOException {
        listener.close();
        for (Socket socket : sockets) {
            socket.close();
        }
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket socket = listener.accept();
                sockets.add(socket);
                Thread.ofVirtual().name("fake-event-conn").start(() -> handle(socket));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void handle(Socket socket) {
        Connection connection = new Connection(socket);
        try {
            Request request = read(socket.getInputStream());
            requests.add(request);
            latch(requestLatches, requests.size()).countDown();
            Reply reply = script.poll();
            (reply == null ? stream() : reply).serve(socket, connection);
        } catch (IOException e) {
            // a connection that fails while it is being answered is the client's business
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Request read(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.ISO_8859_1));
        String line = reader.readLine();
        Map<String, String> headers = new ConcurrentHashMap<>();
        for (String header = reader.readLine(); header != null && !header.isEmpty(); header = reader.readLine()) {
            int colon = header.indexOf(':');
            headers.put(header.substring(0, colon).toLowerCase(Locale.ROOT), header.substring(colon + 1).trim());
        }
        return new Request(line, headers);
    }

    /** An open event stream: 200, {@code text/event-stream}, chunked, held until a test ends it. */
    public Reply stream() {
        return streamOf("text/event-stream", null);
    }

    /**
     * Answers 200 with the given content type and sends {@code body} at once, then holds the connection open: with
     * {@code text/html} and an event in the body, it is a page that merely looks like a stream.
     */
    public Reply streamOf(String contentType, String body) {
        return (socket, connection) -> {
            streamHeaders(socket.getOutputStream(), contentType);
            int open = 1;
            for (Connection earlier : connections) {
                if (!earlier.isClientGone()) {
                    open++;
                }
            }
            peak.accumulateAndGet(open, Math::max);
            connections.add(connection);
            if (body != null) {
                connection.send(body);
            }
            latch(connectionLatches, connections.size()).countDown();
            connection.pump();
        };
    }

    /** Closes the connection with a TCP reset as soon as the request is read, before any answer. */
    public static Reply reset() {
        return (socket, connection) -> {
            socket.setSoLinger(true, 0);
            socket.close();
        };
    }

    /** Holds the response headers until the latch is released, then opens a stream. */
    public Reply holdHeaders(CountDownLatch release) {
        return (socket, connection) -> {
            release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            stream().serve(socket, connection);
        };
    }

    /** Answers a status with a problem body and, if given, a {@code Retry-After}. */
    public static Reply status(int code, String retryAfter) {
        return (socket, connection) -> {
            String body = "{\"type\":\"urn:home-control:problem:test\",\"status\":" + code + "}";
            StringBuilder head = new StringBuilder("HTTP/1.1 ").append(code).append(" Test\r\n")
                .append("Content-Type: application/problem+json\r\n")
                .append("Content-Length: ").append(body.getBytes(StandardCharsets.UTF_8).length).append("\r\n");
            if (retryAfter != null) {
                head.append("Retry-After: ").append(retryAfter).append("\r\n");
            }
            head.append("Connection: close\r\n\r\n").append(body);
            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            socket.close();
        };
    }

    /** Answers any status with the given content type and body, then closes. */
    public static Reply answer(int code, String contentType, String body) {
        return (socket, connection) -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            OutputStream out = socket.getOutputStream();
            out.write(("HTTP/1.1 " + code + " Test\r\nContent-Type: " + contentType + "\r\nContent-Length: "
                + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
            socket.close();
        };
    }

    /** Answers 200 with a content type that is not an event stream. */
    public static Reply notAStream() {
        return (socket, connection) -> {
            OutputStream out = socket.getOutputStream();
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\n"
                + "Connection: close\r\n\r\nhi").getBytes(StandardCharsets.UTF_8));
            out.flush();
            socket.close();
        };
    }

    private static void streamHeaders(OutputStream out, String contentType) throws IOException {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + contentType + "\r\nTransfer-Encoding: chunked\r\n"
            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** One open stream, and the handle a test uses to push bytes down it, end it and learn the client left. */
    public static final class Connection {

        private final Socket socket;
        private final BlockingQueue<String> chunks = new LinkedBlockingQueue<>();
        private boolean gone;

        Connection(Socket socket) {
            this.socket = socket;
        }

        /** Sends raw text, exactly as given. */
        public void send(String raw) {
            chunks.add(raw);
        }

        /** Ends the stream cleanly from the service's side. */
        public void end() {
            chunks.add(CLOSE);
        }

        /** Drops the connection with a TCP reset, as a service that died would. */
        public void reset() {
            chunks.add(RESET);
        }

        /**
         * Blocks until the client has closed its end (or reset the connection), which it learns by reading the
         * socket; nothing is written to the client meanwhile.
         */
        public void awaitClientGone() {
            long limit = System.nanoTime() + TestPatience.NETWORK.toNanos();
            while (!isClientGone()) {
                if (System.nanoTime() > limit) {
                    throw new AssertionError("The client never closed the stream");
                }
                Pause.until(Deadline.after(Ticker.system(), POLL));
            }
        }

        /** Whether the client's end is closed: a read sees end of file or an error, and a quiet socket is open. */
        synchronized boolean isClientGone() {
            if (gone) {
                return true;
            }
            try {
                socket.setSoTimeout(POLL_MILLIS);
                if (socket.getInputStream().read() < 0) {
                    gone = true;
                }
            } catch (SocketTimeoutException e) {
                return false;
            } catch (IOException e) {
                gone = true;
            }
            return gone;
        }

        private void pump() throws IOException, InterruptedException {
            OutputStream out = socket.getOutputStream();
            try {
                while (true) {
                    String chunk = chunks.poll(20, TimeUnit.MILLISECONDS);
                    if (CLOSE.equals(chunk)) {
                        out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        socket.close();
                        return;
                    }
                    if (RESET.equals(chunk)) {
                        socket.setSoLinger(true, 0);
                        socket.close();
                        return;
                    }
                    if (chunk != null) {
                        write(out, chunk);
                    }
                }
            } catch (IOException e) {
                // the client is gone; isClientGone() learns it by reading
            }
        }

        private static void write(OutputStream out, String text) throws IOException {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            out.write((Integer.toHexString(bytes.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(bytes);
            out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }
    }

    /** Lists, for a test's failure message, what the requests looked like. */
    @Override
    public String toString() {
        List<String> lines = new ArrayList<>();
        requests.forEach(request -> lines.add(request.line()));
        return "FakeEventServer" + lines;
    }
}
