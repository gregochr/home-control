package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Every file under {@code sonos-service/src/test}, whatever its extension, decodes as UTF-8 and is clean. */
class SonosFixtureScanTest {

    private static final Path TEST_ROOT = Path.of("src", "test");
    private static final Path RESOURCES = TEST_ROOT.resolve("resources");

    static Stream<Path> files() throws IOException {
        return SonosFixtureScanner.filesUnder(TEST_ROOT).stream();
    }

    @ParameterizedTest
    @MethodSource("files")
    void everyFileUnderSrcTestHoldsOnlyFakeValues(Path file) throws IOException {
        List<String> problems = SonosFixtureScanner.problemsIn(file, file.startsWith(RESOURCES));

        assertThat(problems).as(file.toString()).isEmpty();
    }

    @Test
    void thereAreFixturesAndTestSourcesToScan() throws IOException {
        List<String> names = files().map(path -> path.getFileName().toString()).toList();

        assertThat(names).contains("stereo-pair.xml", "favourites-all.xml", "SonosFixtureScanner.java",
            "FakeSpeaker.java", "device-description.xml", "xxe-external-entity.xml");
        assertThat(names.size()).isGreaterThan(50);
    }
}
