package org.gregochr.home.sonos.device;

import java.util.Arrays;
import java.util.Objects;

import org.gregochr.home.platform.core.media.ImageType;

/**
 * What an art fetch came to. A fetch never throws for a device failure and never marks a player offline: art
 * failing says nothing about commands.
 */
public sealed interface ArtResult {

    /**
     * An image that passed every check: its type is the one the header and the bytes agree on, and its size is
     * within the limits.
     *
     * @param type the type
     * @param bytes the image, copied in and out
     */
    record Image(ImageType type, byte[] bytes) implements ArtResult {

        /**
         * Copies the bytes.
         *
         * @throws NullPointerException if a part is null
         */
        public Image {
            Objects.requireNonNull(type, "type");
            bytes = Objects.requireNonNull(bytes, "bytes").clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        /**
         * How many bytes the image is.
         *
         * @return the size
         */
        public int size() {
            return bytes.length;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Image image && type == image.type && Arrays.equals(bytes, image.bytes);
        }

        @Override
        public int hashCode() {
            return Objects.hash(type, Arrays.hashCode(bytes));
        }

        @Override
        public String toString() {
            return "Image[type=" + type + ", bytes=" + bytes.length + "]";
        }
    }

    /**
     * A rule refused the fetch or the answer.
     *
     * @param reason which rule
     */
    record Refused(ArtRefusal reason) implements ArtResult {

        /**
         * Checks the reason.
         *
         * @throws NullPointerException if the reason is null
         */
        public Refused {
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** The speaker has no such art: it answered 404 (or another client error). */
    record NotFound() implements ArtResult {
    }

    /** The speaker answered 5xx, or could not be reached. */
    record SpeakerError() implements ArtResult {
    }

    /** The fetch ran past its deadline. */
    record TimedOut() implements ArtResult {
    }

    /** The chosen player is no longer in the household. */
    record SourceGone() implements ArtResult {
    }
}
