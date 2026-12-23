package org.gregochr.home.sonos.relay;

import java.io.IOException;
import java.time.Duration;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * Where a station's audio comes from. The implementation applies the address rules; it never puts the address, or
 * anything a host said, into an exception.
 */
public interface Upstream {

    /**
     * Opens an address and reads the head of the answer. Any redirect has been followed when this returns.
     *
     * @param address the station's address
     * @param deadline when connecting and reading the head must be over
     * @return the answer, with its audio still to read
     * @throws IOException if the address is refused, cannot be reached or does not answer in time
     */
    Stream open(StationAddress address, Deadline deadline) throws IOException;

    /** One open answer. {@link #close()} may be called from any thread and ends a blocked {@link #read}. */
    interface Stream extends AutoCloseable {

        /** The status of the answer; an {@code ICY 200 OK} is 200. */
        int status();

        /** The {@code Content-Type}, or null. */
        String contentType();

        /** Whether the answer declares a length. */
        boolean hasLength();

        /** The number of audio bytes between two metadata blocks, or 0 if there are none. */
        int metadataInterval();

        /**
         * Reads more of the answer's body.
         *
         * @param into where to put it
         * @param timeout how long to wait for any of it
         * @return the number of bytes, or -1 at the end of the body
         * @throws java.net.SocketTimeoutException if nothing arrives in time
         * @throws IOException if the connection fails or is closed
         */
        int read(byte[] into, Duration timeout) throws IOException;

        @Override
        void close();
    }
}
