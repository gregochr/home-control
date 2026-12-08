package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppKeyFileTest {

    @TempDir
    Path directory;

    @Test
    void theKeyComesFromTheFileWithItsTrailingNewlineStripped() throws IOException {
        Path file = directory.resolve("hue.app-key");
        Files.writeString(file, "test-app-key-0000\n");

        assertThat(AppKeyFile.read(file).value()).isEqualTo("test-app-key-0000");
    }

    @Test
    void toStringNeverShowsTheKey() {
        AppKey key = new AppKey("test-app-key-0000");

        assertThat(key).hasToString("[redacted]");
        assertThat("key is " + key).doesNotContain("test-app-key-0000");
    }

    @Test
    void aMissingFileFailsStartupAndPointsToSetup() {
        Path file = directory.resolve("missing");

        assertThatIllegalStateException().isThrownBy(() -> AppKeyFile.read(file))
            .withMessageContaining("does not exist").withMessageContaining("docs/SETUP.md")
            .withMessageContaining("Making a new key, or revoking the old one");
    }

    @Test
    void anUnreadableFileFailsStartupAndPointsToSetup() {
        // A directory can't be read as a file, whoever runs the test.
        assertThatIllegalStateException().isThrownBy(() -> AppKeyFile.read(directory))
            .withMessageContaining("cannot be read").withMessageContaining("docs/SETUP.md");
    }

    @Test
    void aFileThatIsNotUtf8CannotBeRead() throws IOException {
        Path file = directory.resolve("binary");
        Files.write(file, new byte[] {(byte) 0xC3, (byte) 0x28});

        assertThatIllegalStateException().isThrownBy(() -> AppKeyFile.read(file))
            .withMessageContaining("cannot be read");
    }

    @Test
    void anEmptyFileFailsStartupAndPointsToSetup() throws IOException {
        Path file = directory.resolve("empty");
        Files.writeString(file, " \n\t\n");

        assertThatIllegalStateException().isThrownBy(() -> AppKeyFile.read(file))
            .withMessageContaining("is empty").withMessageContaining("docs/SETUP.md");
    }

    @Test
    void aFileWithMoreThanOneWordFailsWithoutRevealingIt() throws IOException {
        Path file = directory.resolve("two-words");
        Files.writeString(file, "secret-part-one secret-part-two", StandardCharsets.UTF_8);

        assertThatIllegalStateException().isThrownBy(() -> AppKeyFile.read(file))
            .withMessageContaining("more than one word").withMessageNotContaining("secret-part");
    }

    @Test
    void aKeyWithAControlCharacterIsRefused() throws IOException {
        Path file = directory.resolve("control");
        Files.writeString(file, "abc\u0001def");

        assertThatIllegalStateException().isThrownBy(() -> AppKeyFile.read(file))
            .withMessageContaining("characters a key cannot have");
    }
}
