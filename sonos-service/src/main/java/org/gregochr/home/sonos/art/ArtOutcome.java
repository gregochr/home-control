package org.gregochr.home.sonos.art;

import java.nio.ByteBuffer;
import java.util.Objects;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.problem.Problem;

/** What an art request came to, for the endpoint to turn into a response. It never holds a reference or a path. */
public sealed interface ArtOutcome {

    /**
     * The image.
     *
     * @param type the type the bytes were sniffed as
     * @param content the image, a read-only view of bytes that are never changed
     * @param artId the id of the art that was fetched, which is the {@code ETag} (not necessarily the room's id now)
     */
    record Served(ImageType type, ByteBuffer content, String artId) implements ArtOutcome {

        /**
         * Keeps a read-only view.
         *
         * @throws NullPointerException if a part is null
         */
        public Served {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(artId, "artId");
            content = Objects.requireNonNull(content, "content").asReadOnlyBuffer();
        }

        /**
         * Copies the bytes in.
         *
         * @param type the type the bytes were sniffed as
         * @param bytes the image, which the caller may change afterwards
         * @param artId the id of the art that was fetched
         */
        public Served(ImageType type, byte[] bytes, String artId) {
            this(type, ByteBuffer.wrap(Objects.requireNonNull(bytes, "bytes").clone()), artId);
        }

        @Override
        public ByteBuffer content() {
            return content.duplicate();
        }

        /**
         * The image, copied out for a caller that needs an array.
         *
         * @return a new array
         */
        public byte[] bytes() {
            ByteBuffer read = content();
            byte[] out = new byte[read.remaining()];
            read.get(out);
            return out;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Served served && type == served.type && artId.equals(served.artId)
                && content.equals(served.content);
        }

        @Override
        public int hashCode() {
            return Objects.hash(type, artId, content);
        }

        @Override
        public String toString() {
            return "Served[type=" + type + ", bytes=" + content.remaining() + "]";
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
