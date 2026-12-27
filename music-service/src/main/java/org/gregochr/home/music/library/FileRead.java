package org.gregochr.home.music.library;

import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * One reading of the list file: its bytes, or why there are none. Two readings are equal when their bytes, or their
 * reasons, are, which is how a half-saved file is told from a settled one.
 *
 * @param content the bytes, or null if the read failed
 * @param failure why it failed, or null
 */
public record FileRead(ByteBuffer content, ProblemReason failure) {

    /**
     * Checks that exactly one part is given.
     *
     * @throws IllegalArgumentException if both or neither are
     */
    public FileRead {
        if ((content == null) == (failure == null)) {
            throw new IllegalArgumentException("A read has either content or a failure");
        }
        content = content == null ? null : content.asReadOnlyBuffer();
    }

    static FileRead of(byte[] bytes) {
        return new FileRead(ByteBuffer.wrap(bytes.clone()), null);
    }

    static FileRead failed(ProblemReason reason) {
        return new FileRead(null, Objects.requireNonNull(reason, "reason"));
    }

    byte[] bytes() {
        byte[] copy = new byte[content.remaining()];
        content.duplicate().get(copy);
        return copy;
    }

    @Override
    public ByteBuffer content() {
        return content == null ? null : content.asReadOnlyBuffer();
    }

    @Override
    public String toString() {
        return failure == null ? "FileRead[bytes]" : "FileRead[" + failure.label() + "]";
    }
}
