package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import tools.jackson.databind.JsonNode;

/** Every saved fixture holds only fake values, and the scanner that says so does find what it looks for. */
class FixtureScanTest {

    private static final String FIXTURE_DIRECTORY = "/hue/fixtures";

    static Stream<Path> fixtures() throws Exception {
        Path directory = Path.of(FixtureScanTest.class.getResource(FIXTURE_DIRECTORY).toURI());
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.toString().endsWith(".json")).toList().stream();
        }
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    void everyFixtureHoldsOnlyFakeValues(Path fixture) throws IOException {
        String text = Files.readString(fixture, StandardCharsets.UTF_8);
        JsonNode parsed = BridgeJson.mapper().readTree(text);

        assertThat(FixtureScanner.problems(text, parsed)).as(fixture.getFileName().toString()).isEmpty();
    }

    @Test
    void thereAreFixturesToScan() throws Exception {
        assertThat(fixtures().map(path -> path.getFileName().toString()))
            .contains(Fixtures.RESOURCES, Fixtures.EVENT_UPDATE);
    }

    @Test
    void theFixtureHasThisBridgesStructure() {
        JsonNode data = Fixtures.json(Fixtures.RESOURCES).path("data");
        List<String> types = data.valueStream().map(resource -> resource.path("type").stringValue()).toList();

        assertThat(types.stream().filter("room"::equals)).hasSize(1);
        assertThat(types.stream().filter("zone"::equals)).hasSize(3);
        assertThat(types.stream().filter("scene"::equals)).hasSize(19);
        assertThat(types.stream().filter("grouped_light"::equals)).hasSize(5);
        assertThat(types).doesNotContain("bridge_home", "geolocation", "homekit", "matter");
        assertThat(data.valueStream().filter(resource -> resource.has("id_v1"))).isEmpty();
    }

    @Test
    void scannerFindsARealLookingUuid() {
        assertThat(problems("{\"id\":\"3f2c9a10-7b1e-4c55-9d0a-1e2f3a4b5c6d\"}"))
            .anyMatch(problem -> problem.contains("UUID"));
    }

    @Test
    void scannerAcceptsAFakeUuid() {
        assertThat(problems("{\"id\":\"" + FakeIds.ROOM_1 + "\"}")).isEmpty();
    }

    @Test
    void scannerFindsASixOctetHardwareAddress() {
        assertThat(problems("{\"x\":\"00:17:88:ab:cd:ef\"}")).anyMatch(problem -> problem.contains("6-octet"));
        assertThat(problems("{\"x\":\"00-17-88-ab-cd-ef\"}")).anyMatch(problem -> problem.contains("6-octet"));
    }

    @Test
    void scannerFindsABareTwelveCharacterHardwareAddress() {
        assertThat(problems("{\"mac\":\"001788abcdef\"}")).anyMatch(problem -> problem.contains("12-character"));
    }

    @Test
    void scannerDoesNotMistakeTheLastGroupOfAFakeIdForAHardwareAddress() {
        assertThat(problems("{\"id\":\"" + FakeIds.ALL.iterator().next() + "\"}")).isEmpty();
    }

    @Test
    void scannerFindsAnEightOctetHardwareAddress() {
        assertThat(problems("{\"x\":\"00:17:88:ff:fe:ab:cd:ef\"}")).anyMatch(problem -> problem.contains("8-octet"));
    }

    @Test
    void scannerFindsASixteenCharacterHexStringOtherThanTheFakeBridgeId() {
        assertThat(problems("{\"bridge_id\":\"0123456789abcdef\"}")).anyMatch(problem -> problem.contains("16"));
        assertThat(problems("{\"bridge_id\":\"" + FakeIds.BRIDGE_ID + "\"}")).isEmpty();
    }

    @Test
    void scannerFindsAnIdV1Path() {
        assertThat(problems("{\"id_v1\":\"/lights/1\"}")).anyMatch(problem -> problem.contains("id_v1"));
    }

    @Test
    void scannerFindsAnAddressOutsideTheDocumentationRanges() {
        assertThat(problems("{\"ip\":\"192.168.1.20\"}")).anyMatch(problem -> problem.contains("192.168.1.20"));
        assertThat(problems("{\"ip\":\"10.0.0.1\"}")).hasSize(1);
        assertThat(problems("{\"a\":\"192.0.2.10\",\"b\":\"198.51.100.7\",\"c\":\"203.0.113.9\"}")).isEmpty();
    }

    @Test
    void scannerFindsATypeV1DoesNotUse() {
        assertThat(problems("{\"type\":\"geolocation\"}")).anyMatch(problem -> problem.contains("geolocation"));
        assertThat(problems("{\"owner\":{\"rtype\":\"entertainment\"}}"))
            .anyMatch(problem -> problem.contains("entertainment"));
        assertThat(problems("{\"owner\":{\"rtype\":\"bridge_home\"},\"type\":\"light\"}")).isEmpty();
    }

    private static List<String> problems(String json) {
        return FixtureScanner.problems(json, BridgeJson.mapper().readTree(json));
    }
}
