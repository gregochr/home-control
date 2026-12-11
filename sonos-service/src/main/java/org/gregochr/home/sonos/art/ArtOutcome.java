package org.gregochr.home.sonos.art;

import java.util.Arrays;
import java.util.Objects;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.problem.Problem;

/** What an art request came to, for the endpoint to turn into a response. It never holds a reference or a path. */
public sealed interface ArtOutcome {

    /**
     * The image.
     *
     * @param type the type the bytes were sniffed as
     * @param bytes the image, copied in and out
     * @param artId the id of the art that was fetched, which is the {@code ETag} (not necessarily the room's id now)
     */
    record Served(ImageType type, byte[] bytes, String artId) implements ArtOutcome {

        /**
         * Copies the bytes.
         *
         * @throws NullPointerException if a part is null
         */
        public Served {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(artId, "artId");
            bytes = Objects.requireNonNull(bytes, "bytes").clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Served served && type == served.type && artId.equals(served.artId)
                && Arrays.equals(bytes, served.bytes);
        }

        @Override
        public int hashCode() {
            return Objects.hash(type, artId, Arrays.hashCode(bytes));
        }

        @Override
        public String toString() {
            return "Served[type=" + type + ", bytes=" + bytes.length + "]";
        }
    }

    /**
     * The client's copy is current: its {@code If-None-Match} names the art's present id.
     *
     * @param artId the id, which is the {@code ETag}
     */
    record NotModified(String artId) implements ArtOutcome {
    }

    /**
     * The request failed.
     *
     * @param problem what to answer
     */
    record Failed(Problem problem) implements ArtOutcome {
    }
}
