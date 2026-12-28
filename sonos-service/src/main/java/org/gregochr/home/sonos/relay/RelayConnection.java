package org.gregochr.home.sonos.relay;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;

/** One speaker's connection to the relay, from its request head to its end. */
final class RelayConnection {

    /** The audio bytes between two title blocks sent to a listener. */
    static final int METADATA_INTERVAL = 8_000;
    /** How long a listener waits for the first audio. */
    static final Duration FIRST_AUDIO = Duration.ofSeconds(10);
    private static final Duration SLICE = Duration.ofSeconds(1);
    private static final String PATH = "/radio/";

    private final Socket socket;
    private final Function<String, Optional<Station>> stations;
    private final LongSupplier ticker;
    private final AtomicReference<EndReason> ended = new AtomicReference<>();
    /** When the request head, or the write now running, must be done; null when neither is. */
    private final AtomicReference<Deadline> due = new AtomicReference<>();

    RelayConnection(Socket socket, Function<String, Optional<Station>> stations, LongSupplier ticker) {
        this.socket = socket;
        this.stations = stations;
        this.ticker = ticker;
        due.set(Deadline.after(ticker, RelayServer.HEAD_TIME));
    }

    /** Ends the connection if what it is doing has taken too long. */
    void expire() {
        Deadline deadline = due.get();
        if (deadline != null && deadline.hasPassed()) {
            // A late request head has no listener yet, so only a stuck write is ever reported.
            end(EndReason.WRITE_STUCK);
        }
    }

    /** Ends the connection for the first reason given; closing the socket releases a blocked read or write. */
    void end(EndReason reason) {
        ended.compareAndSet(null, reason);
        Quietly.close(socket);
    }

    void serve() {
        try {
            Optional<RequestHead> head = RequestHead.read(socket.getInputStream());
            due.set(null);
            if (head.isPresent()) {
                answer(head.get(), socket.getOutputStream());
            }
        } catch (IOException e) {
            ended.compareAndSet(null, EndReason.CLIENT_CLOSED);
        } finally {
            end(EndReason.CLIENT_CLOSED);
        }
    }

    private void answer(RequestHead head, OutputStream out) throws IOException {
        Optional<Station> station = head.path().startsWith(PATH)
            ? stations.apply(head.path().substring(PATH.length())) : Optional.empty();
        boolean get = "GET".equals(head.method());
        if (!get && !"HEAD".equals(head.method())) {
            status(out, "405 Method Not Allowed");
        } else if (station.isEmpty()) {
            status(out, "404 Not Found");
        } else if (get) {
            play(station.get(), head.wantsTitles(), out);
        } else {
            write(out, headers(station.get(), head.wantsTitles()));
        }
    }

    private void play(Station station, boolean titles, OutputStream out) throws IOException {
        // Set before joining, so that whoever sees the listener knows its wait has begun.
        Deadline first = Deadline.after(ticker, FIRST_AUDIO);
        Optional<Listener> joined = station.listen(socket.getInetAddress());
        if (joined.isEmpty()) {
            status(out, "503 Service Unavailable");
            return;
        }
        Listener listener = joined.get();
        try {
            watch();
            send(station, listener, first, titles ? new IcyWriter(METADATA_INTERVAL) : null, out);
        } catch (IOException e) {
            ended.compareAndSet(null, EndReason.CLIENT_CLOSED);
        } finally {
            listener.close(Optional.ofNullable(ended.get()).orElse(EndReason.CLIENT_CLOSED));
        }
    }

    private void send(Station station, Listener listener, Deadline first, IcyWriter titles, OutputStream out)
            throws IOException {
        boolean started = false;
        try {
            while (ended.get() == null) {
                // Never past the first audio's time: a wait dated after that time had gone by would not end for it.
                Optional<Chunk> chunk = listener.next(started ? Deadline.after(ticker, SLICE) : first.atMost(SLICE));
                if (chunk.isPresent()) {
                    if (!started) {
                        write(out, headers(station, titles != null));
                        started = true;
                    }
                    byte[] audio = chunk.get().audio();
                    write(out, titles == null ? audio : titles.wrap(audio, chunk.get().title()));
                    listener.took();
                } else if (listener.ended()) {
                    ended.compareAndSet(null, EndReason.STATION_ENDED);
                } else if (!started && first.hasPassed()) {
                    status(out, "503 Service Unavailable");
                    ended.compareAndSet(null, EndReason.NO_AUDIO);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ended.compareAndSet(null, EndReason.SHUTDOWN);
        }
    }

    /** Notices a listener going away while there is nothing to write to it. */
    private void watch() {
        Thread.ofVirtual().name("relay-watch").start(() -> {
            try (InputStream in = socket.getInputStream()) {
                in.transferTo(OutputStream.nullOutputStream());
            } catch (IOException e) {
                // Reset or closed: the same as the end of the stream.
            }
            end(EndReason.CLIENT_CLOSED);
        });
    }

    private static byte[] headers(Station station, boolean titles) {
        StringBuilder head = new StringBuilder("HTTP/1.1 200 OK\r\nContent-Type: ")
            .append(station.contentType().orElse("audio/mpeg"))
            .append("\r\nCache-Control: no-store\r\nConnection: close\r\n");
        if (titles) {
            head.append("icy-metaint: ").append(METADATA_INTERVAL).append("\r\n");
        }
        return head.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII);
    }

    private void status(OutputStream out, String status) throws IOException {
        write(out, ("HTTP/1.1 " + status + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    }

    private void write(OutputStream out, byte[] bytes) throws IOException {
        due.set(Deadline.after(ticker, RelayServer.WRITE_TIME));
        try {
            out.write(bytes);
            out.flush();
        } finally {
            due.set(null);
        }
    }
}
