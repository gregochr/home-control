package org.gregochr.home.music.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Reads the list file: a regular file of at most {@value #MAX_BYTES} bytes. A failure is a reading too, never an
 * exception. The kind of file is checked before it is opened, as opening a pipe would not return.
 */
public final class ListFile implements Supplier<FileRead> {

    /** The largest file that is read. */
    static final int MAX_BYTES = 65_536;

    private final Path path;

    /**
     * Creates the reader.
     *
     * @param path the file
     */
    public ListFile(Path path) {
        this.path = Objects.requireNonNull(path, "path");
    }

    @Override
    public FileRead get() {
        try {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
            if (!attributes.isRegularFile()) {
                return FileRead.failed(ProblemReason.NOT_A_FILE);
            }
            return content();
        } catch (NoSuchFileException e) {
            return FileRead.failed(ProblemReason.MISSING);
        } catch (IOException e) {
            return FileRead.failed(ProblemReason.UNREADABLE);
        }
    }

    private FileRead content() throws IOException {
        try (InputStream stream = Files.newInputStream(path)) {
            // One byte more than the limit, so a file that is too large is told from one that fills it.
            byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
            return bytes.length > MAX_BYTES ? FileRead.failed(ProblemReason.TOO_LARGE) : FileRead.of(bytes);
        }
    }
}
