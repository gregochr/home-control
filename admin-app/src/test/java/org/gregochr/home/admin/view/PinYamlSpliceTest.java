package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.admin.testing.SpringYaml;
import org.junit.jupiter.api.Test;

/**
 * What the page tells the owner to do is done here: the block it offers replaces the {@code pins:} block under
 * {@code sonos:} or {@code hue:} of the committed {@code config.example.yaml}, and the result is read with Spring
 * Boot's loader and binder, as a service reads its file. A pin typed in under a kind that had only a comment must
 * give valid YAML too.
 */
class PinYamlSpliceTest {

    private static final Path EXAMPLE = Path.of("..", "config.example.yaml");
    private static final String LOUNGE_ID = "0123456789abcdef";
    private static final String BED_ID = "fedcba9876543210";
    private static final String RADIO_ID = "00112233445566ff";
    private static final String CHOOSE_ID = "ffeeddccbbaa9988";

    private static List<String> example() throws IOException {
        return Files.readAllLines(EXAMPLE);
    }

    private static int indent(String line) {
        return line.length() - line.stripLeading().length();
    }

    /** Replaces the {@code pins:} block under {@code section:} by the given block, as the page says to. */
    private static String splice(List<String> lines, String section, String block) {
        int start = lines.indexOf(section + ":");
        int pins = start + 1;
        while (!lines.get(pins).equals("  pins:") && !lines.get(pins).startsWith("  pins: ")) {
            pins++;
        }
        int end = pins + 1;
        while (end < lines.size() && (lines.get(end).isBlank() ? false : indent(lines.get(end)) > 2)) {
            end++;
        }
        List<String> out = new ArrayList<>(lines.subList(0, pins));
        out.addAll(block.lines().toList());
        out.addAll(lines.subList(end, lines.size()));
        return String.join("\n", out) + "\n";
    }

    private static PinYaml.Block sonosBlock(PinYaml.Pin lounge, List<String> unkeyed) {
        return PinYaml.block(List.of(
            new PinYaml.Group("rooms", lounge == null ? List.of() : List.of(lounge), unkeyed),
            new PinYaml.Group("favourites", List.of(new PinYaml.Pin("radio_one", RADIO_ID, "Radio One")), List.of())));
    }

    @Test
    void theExampleItselfBindsToEmptyPins() throws IOException {
        String text = String.join("\n", example()) + "\n";

        assertThat(SpringYaml.pins(text, "sonos.pins")).isEqualTo(Map.of("rooms", Map.of(), "favourites", Map.of()));
        assertThat(SpringYaml.pins(text, "hue.pins")).isEqualTo(Map.of("rooms", Map.of(), "zones", Map.of(),
            "scenes", Map.of(), "lights", Map.of()));
    }

    @Test
    void theSonosBlockReplacesTheOldOneAndTheRestOfTheFileIsUntouched() throws IOException {
        PinYaml.Block block = sonosBlock(new PinYaml.Pin("on", LOUNGE_ID, "On"), List.of());

        String text = splice(example(), "sonos", block.text());

        assertThat(SpringYaml.pins(text, "sonos.pins")).isEqualTo(Map.of("rooms", Map.of("on", LOUNGE_ID),
            "favourites", Map.of("radio_one", RADIO_ID)));
        assertThat(SpringYaml.text(text, "sonos.volume-step")).isEqualTo("3");
        assertThat(SpringYaml.text(text, "sonos.favourites-refresh")).isEqualTo("10m");
        assertThat(SpringYaml.text(text, "hue.bridge-id")).isEqualTo("001788fffeXXXXXX");
        assertThat(SpringYaml.pins(text, "hue.pins")).hasSize(4);
        assertThat(text.lines().filter(line -> line.startsWith("  pins:")).count()).isEqualTo(2);
    }

    @Test
    void theHueBlockReplacesTheOldOneUnderHue() throws IOException {
        PinYaml.Block block = PinYaml.block(List.of(
            new PinYaml.Group("rooms", List.of(new PinYaml.Pin("lounge", LOUNGE_ID, "")), List.of()),
            new PinYaml.Group("zones", List.of(), List.of(new PinYaml.Pin("guest", BED_ID, "")), List.of()),
            new PinYaml.Group("scenes", List.of(), List.of()),
            new PinYaml.Group("lights", List.of(), List.of(CHOOSE_ID))));

        String text = splice(example(), "hue", block.text());

        assertThat(SpringYaml.pins(text, "hue.pins")).isEqualTo(Map.of("rooms", Map.of("lounge", LOUNGE_ID),
            "zones", Map.of("guest", BED_ID), "scenes", Map.of(), "lights", Map.of()));
        assertThat(SpringYaml.text(text, "hue.bridge-ip")).isEqualTo("192.0.2.10");
        assertThat(SpringYaml.pins(text, "sonos.pins")).hasSize(2);
        assertThat(SpringYaml.text(text, "deck.server-port")).isEqualTo("8783");
    }

    @Test
    void aKindWithOnlyAChooseCommentTakesAPinTypedInInsteadOfTheComment() throws IOException {
        PinYaml.Block block = sonosBlock(null, List.of(CHOOSE_ID));
        assertThat(block.text()).contains("# choose_a_key: \"" + CHOOSE_ID + "\"");

        String untouched = splice(example(), "sonos", block.text());
        String filledIn = splice(example(), "sonos", block.text().replace("# choose_a_key:", "\"mykey\":"));

        assertThat(SpringYaml.pins(untouched, "sonos.pins")).isEqualTo(Map.of("rooms", Map.of(), "favourites",
            Map.of("radio_one", RADIO_ID)));
        assertThat(SpringYaml.pins(filledIn, "sonos.pins")).isEqualTo(Map.of("rooms", Map.of("mykey", CHOOSE_ID),
            "favourites", Map.of("radio_one", RADIO_ID)));
    }

    @Test
    void aKindWithAPinAndAChooseCommentTakesTheSecondPinToo() throws IOException {
        PinYaml.Block block = sonosBlock(new PinYaml.Pin("lounge", LOUNGE_ID, ""), List.of(CHOOSE_ID));

        String filledIn = splice(example(), "sonos", block.text().replace("# choose_a_key:", "\"mykey\":"));

        assertThat(SpringYaml.pins(filledIn, "sonos.pins").get("rooms")).isEqualTo(Map.of("lounge", LOUNGE_ID,
            "mykey", CHOOSE_ID));
    }

    @Test
    void aSecondPinsBlockBesideTheOldOneStopsTheServiceFromStarting() throws IOException {
        String beside = String.join("\n", example()) + "\nsonos:\n" + sonosBlock(null, List.of()).text();
        List<String> twice = new ArrayList<>(example());
        twice.add(twice.indexOf("  pins:                        # optional: pin (or rename) a key to a resource's "
            + "hashed id from GET /v1/catalogue"), "  pins:");

        assertThatThrownBy(() -> SpringYaml.binder(beside)).hasStackTraceContaining("duplicate key");
        assertThatThrownBy(() -> SpringYaml.binder(String.join("\n", twice) + "\n"))
            .hasStackTraceContaining("duplicate key");
    }

    @Test
    void theHouseholdLineReplacesTheHouseholdLineOfTheExampleAndAddingASecondOneDoesNotStart() throws IOException {
        List<String> lines = example();
        int at = lines.stream().filter(line -> line.startsWith("  household:")).map(lines::indexOf).findFirst()
            .orElseThrow();
        List<String> replaced = new ArrayList<>(lines);
        replaced.set(at, "  " + PinYaml.householdLine(RADIO_ID));
        List<String> added = new ArrayList<>(lines);
        added.add(at + 1, "  " + PinYaml.householdLine(RADIO_ID));

        assertThat(SpringYaml.text(String.join("\n", lines) + "\n", "sonos.household")).isEmpty();
        assertThat(SpringYaml.text(String.join("\n", replaced) + "\n", "sonos.household")).isEqualTo(RADIO_ID);
        assertThatThrownBy(() -> SpringYaml.binder(String.join("\n", added) + "\n"))
            .hasStackTraceContaining("duplicate key");
    }
}
