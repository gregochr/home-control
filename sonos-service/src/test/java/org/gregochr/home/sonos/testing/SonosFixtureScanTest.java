package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Every text file under {@code sonos-service/src/test}, fixtures, test sources and resources alike, is clean. */
class SonosFixtureScanTest {

    private static final Path TEST_ROOT = Path.of("src", "test");
    private static final Path RESOURCES = TEST_ROOT.resolve("resources");
    private static final Set<String> TEXT_EXTENSIONS = Set.of("java", "xml", "json", "yaml", "yml", "properties",
        "txt", "md");

    static Stream<Path> files() throws IOException {
        try (Stream<Path> walk = Files.walk(TEST_ROOT)) {
            return walk.filter(Files::isRegularFile).filter(SonosFixtureScanTest::isText).sorted().toList().stream();
        }
    }

    private static boolean isText(Path file) {
        String name = file.getFileName().toString();
        return TEXT_EXTENSIONS.contains(name.substring(name.lastIndexOf('.') + 1));
    }

    @ParameterizedTest
    @MethodSource("files")
    void everyFileUnderSrcTestHoldsOnlyFakeValues(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);

        List<String> problems = SonosFixtureScanner.problems(text, file.startsWith(RESOURCES));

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
