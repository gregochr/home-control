package org.gregochr.home.music.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Reading the file: what counts as a reading and why there is none. */
class ListFileTest {

    @TempDir
    Path directory;

    private FileRead read(Path path) {
        return new ListFile(path).get();
    }

    @Test
    void aFileIsReadAsItsBytes() throws IOException {
        Path file = Files.writeString(directory.resolve("music.yaml"), Lists.GOOD);

        FileRead read = read(file);

        assertThat(read).isEqualTo(Lists.read(Lists.GOOD));
        assertThat(read.bytes()).isEqualTo(Lists.GOOD.getBytes(StandardCharsets.UTF_8));
        assertThat(read.content()).isEqualTo(ByteBuffer.wrap(read.bytes()));
    }

    @Test
    void aMissingFileIsAReading() {
        assertThat(read(directory.resolve("nothing"))).isEqualTo(FileRead.failed(ProblemReason.MISSING));
        assertThat(FileRead.failed(ProblemReason.MISSING).content()).isNull();
    }

    @Test
    void aDirectoryIsNotAFile() {
        assertThat(read(directory).failure()).isEqualTo(ProblemReason.NOT_A_FILE);
    }

    @Test
    void aFileOfSixtyFourKilobytesIsReadAndOneByteMoreIsNot() throws IOException {
        Path file = directory.resolve("music.yaml");
        Files.write(file, new byte[65_536]);
        assertThat(read(file).bytes()).hasSize(65_536);

        Files.write(file, new byte[65_537]);
        assertThat(read(file).failure()).isEqualTo(ProblemReason.TOO_LARGE);
    }

    @Test
    void aSymbolicLinkIsReadAsWhatItPointsToAndADanglingOneIsMissing() throws IOException {
        Path file = Files.writeString(directory.resolve("real.yaml"), Lists.GOOD);
        Path link = Files.createSymbolicLink(directory.resolve("music.yaml"), file);
        assertThat(read(link)).isEqualTo(Lists.read(Lists.GOOD));

        Files.delete(file);

        assertThat(read(link).failure()).isEqualTo(ProblemReason.MISSING);
    }

    @Test
    void aFileThatCannotBeReadIsUnreadable() throws IOException {
        Path file = Files.writeString(directory.resolve("music.yaml"), Lists.GOOD);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));

        assertThat(read(file).failure()).isEqualTo(ProblemReason.UNREADABLE);
    }

    @Test
    void aReadingHasContentOrAFailureAndNotBoth() {
        assertThatIllegalArgumentException().isThrownBy(() -> new FileRead(null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new FileRead(ByteBuffer.allocate(0),
            ProblemReason.MISSING));
        assertThat(FileRead.failed(ProblemReason.MISSING)).hasToString("FileRead[missing]");
        assertThat(Lists.read("a")).hasToString("FileRead[bytes]");
        assertThat(Lists.read("a")).isNotEqualTo(Lists.read("b"));
    }
}
