package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The YAML the Discovery page offers is checked by parsing it with SnakeYAML, never by comparing text alone: the
 * parsed maps must have exactly the expected keys and values, whatever a device's name holds.
 */
class PinYamlTest {

    private static final String LOUNGE_ID = "0123456789abcdef";
    private static final String BED_ID = "fedcba9876543210";
    private static final String RADIO_ID = "00112233445566ff";
    private static final String CHOOSE_ID = "ffeeddccbbaa9988";

    private static Object parse(String text) {
        return new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
    }

    /** The parsed document of a block, which must be exactly {@code pins:} and what is under it. */
    private static Map<String, Object> pins(Object... kindsAndPins) {
        return Map.of("pins", map(kindsAndPins));
    }

    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static PinYaml.Group rooms(PinYaml.Pin... pins) {
        return new PinYaml.Group("rooms", List.of(pins), List.of());
    }

    @Test
    void theBlockParsesToExactlyTheKeysAndIdsGiven() {
        PinYaml.Block block = PinYaml.block(List.of(
            new PinYaml.Group("rooms", List.of(new PinYaml.Pin("lounge", LOUNGE_ID, "Lounge"),
                new PinYaml.Pin("bed1", BED_ID, "Bedroom")), List.of()),
            new PinYaml.Group("favourites", List.of(new PinYaml.Pin("radio_one", RADIO_ID, "Radio One")),
                List.of())));

        assertThat(block.dropped()).isZero();
        assertThat(parse(block.text())).isEqualTo(pins("rooms", map("lounge", LOUNGE_ID, "bed1", BED_ID),
            "favourites", map("radio_one", RADIO_ID)));
    }

    @Test
    void theBlockIsWrittenWithTwoSpaceIndentsTheNamesAsTrailingCommentsAndAFinalNewline() {
        PinYaml.Block block = PinYaml.block(List.of(
            new PinYaml.Group("rooms", List.of(new PinYaml.Pin("lounge", LOUNGE_ID, "Lounge"),
                new PinYaml.Pin("bed1", BED_ID, "")), List.of(CHOOSE_ID)),
            new PinYaml.Group("favourites", List.of(), List.of())));

        assertThat(block.text()).isEqualTo("""
            pins:
              rooms:
                lounge: "0123456789abcdef"  # Lounge
                bed1: "fedcba9876543210"
                # choose_a_key: "ffeeddccbbaa9988"
              favourites: {}
            """);
    }

    @Test
    void theEmptyCatalogueIsAnEmptyMapForEachKind() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms", List.of(), List.of()),
            new PinYaml.Group("favourites", List.of(), List.of())));

        assertThat(block.dropped()).isZero();
        assertThat(parse(block.text())).isEqualTo(pins("rooms", Map.of(), "favourites", Map.of()));
        assertThat(PinYaml.block(List.of()).text()).isEqualTo("pins:\n");
    }

    @Test
    void anEntryWithNoKeyIsACommentAndTheKindStaysAMapWhenNothingElseIsPinned() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms", List.of(), List.of(CHOOSE_ID))));

        assertThat(block.text()).isEqualTo("""
            pins:
              rooms: {}
                # choose_a_key: "ffeeddccbbaa9988"
            """);
        assertThat(parse(block.text())).isEqualTo(pins("rooms", Map.of()));
    }

    @Test
    void aKeyOrAnIdThatFailsItsCheckIsLeftOutAndCounted() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(
            new PinYaml.Pin("lounge", LOUNGE_ID, ""),
            new PinYaml.Pin("Bad Key", BED_ID, ""),
            new PinYaml.Pin("a: b", BED_ID, ""),
            new PinYaml.Pin("x\ny", BED_ID, ""),
            new PinYaml.Pin("", BED_ID, ""),
            new PinYaml.Pin("1abc", BED_ID, ""),
            new PinYaml.Pin("k".repeat(33), BED_ID, ""),
            new PinYaml.Pin("ok_key", "not an id", ""),
            new PinYaml.Pin("ok_two", "0123456789ABCDEF", ""),
            new PinYaml.Pin("ok_three", "", ""),
            new PinYaml.Pin("ok_four", BED_ID + "\n", ""),
            new PinYaml.Pin("ok_five", "\"" + BED_ID, ""))));

        assertThat(block.dropped()).isEqualTo(11);
        assertThat(parse(block.text())).isEqualTo(pins("rooms", map("lounge", LOUNGE_ID)));
    }

    @Test
    void anIdThatIsNotWellFormedIsNotWrittenAsAChooseComment() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms", List.of(),
            List.of(CHOOSE_ID, "bad id", "", CHOOSE_ID.toUpperCase(Locale.ROOT)))));

        assertThat(block.dropped()).isEqualTo(3);
        assertThat(block.text()).contains("# choose_a_key: \"" + CHOOSE_ID + "\"").doesNotContain("bad id");
        assertThat(parse(block.text())).isEqualTo(pins("rooms", Map.of()));
    }

    @Test
    void aKeyOrAnIdThatRepeatsIsWrittenOnceAndTheRepeatCounted() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(
            new PinYaml.Pin("lounge", LOUNGE_ID, ""),
            new PinYaml.Pin("lounge", BED_ID, ""),
            new PinYaml.Pin("bed1", LOUNGE_ID, ""),
            new PinYaml.Pin("bed2", BED_ID, ""))));

        assertThat(block.dropped()).isEqualTo(2);
        assertThat(parse(block.text())).isEqualTo(pins("rooms", map("lounge", LOUNGE_ID, "bed2", BED_ID)));
    }

    @Test
    void theSameKeyInTwoKindsIsNotARepeat() {
        PinYaml.Block block = PinYaml.block(List.of(
            rooms(new PinYaml.Pin("lounge", LOUNGE_ID, "")),
            new PinYaml.Group("zones", List.of(new PinYaml.Pin("lounge", LOUNGE_ID, "")), List.of())));

        assertThat(block.dropped()).isZero();
        assertThat(parse(block.text())).isEqualTo(pins("rooms", map("lounge", LOUNGE_ID), "zones",
            map("lounge", LOUNGE_ID)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Evil\nbed1: \"0000000000000000\"", "Evil\rbed1: \"0000000000000000\"",
        "Evil\u0085bed1: \"0000000000000000\"", "Evil bed1: \"0000000000000000\"",
        "Evil bed1: \"0000000000000000\"", "Evil‎bed1", "Evil‮bed1", "Evil﻿bed1",
        "Evil # more", "Evil: more", "Evil \" more", "Evil\u0000more", "Evil\tmore", "Evil more",
        "Evil more", "- Evil\n  - more", "{x: y}", "[a, b]", "a: &anchor b", "!!python/object x", "x\n---\ny",
        "x\n...\ny", "%YAML 1.1", "\\u2028", "<script>alert(1)</script>", "{{x}}", "${x}", "Evil 😀 more"})
    void aHostileNameStaysInsideItsCommentAndTheParseIsUnchanged(String hostile) {
        List<PinYaml.Group> groups = List.of(new PinYaml.Group("rooms", List.of(
            new PinYaml.Pin("lounge", LOUNGE_ID, hostile), new PinYaml.Pin("bed1", BED_ID, hostile)),
            List.of(CHOOSE_ID)));

        PinYaml.Block block = PinYaml.block(groups);

        assertThat(block.dropped()).isZero();
        assertThat(parse(block.text())).isEqualTo(pins("rooms", map("lounge", LOUNGE_ID, "bed1", BED_ID)));
        List<String> lines = block.text().lines().toList();
        assertThat(lines).as("a name adds no line").hasSize(5);
        assertThat(lines.get(2)).startsWith("    lounge: \"" + LOUNGE_ID + "\"  # ");
        assertThat(lines.get(3)).startsWith("    bed1: \"" + BED_ID + "\"  # ");
        assertThat(block.text()).doesNotContain("\r").doesNotContain("\u0085").doesNotContain(" ")
            .doesNotContain(" ");
        assertThat(lines.get(2).substring(lines.get(2).indexOf('#') + 1)).doesNotContain("#").doesNotContain(":")
            .doesNotContain("\"");
    }

    @Test
    void aNameMadeOnlyOfStrippedCharactersReadsNoPrintableName() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(new PinYaml.Pin("lounge", LOUNGE_ID, " ‎#:\"\n"),
            new PinYaml.Pin("bed1", BED_ID, "   "))));

        assertThat(block.text()).contains("lounge: \"" + LOUNGE_ID + "\"  # (no printable name)\n")
            .contains("bed1: \"" + BED_ID + "\"  # (no printable name)\n");
        assertThat(parse(block.text())).isEqualTo(pins("rooms", map("lounge", LOUNGE_ID, "bed1", BED_ID)));
    }

    @Test
    void theAllowListKeepsLettersDigitsSpacesAndEightPunctuationCharacters() {
        String allowed = "Café (Zone 1), John's - A_B.C & D";
        assertThat(PinYaml.name("Lounge")).isEqualTo("Lounge");
        assertThat(PinYaml.name(allowed)).isEqualTo(allowed);
        assertThat(PinYaml.name("リビング 2")).isEqualTo("リビング 2");
        assertThat(PinYaml.name("𝒜 b")).as("a letter outside the basic plane").isEqualTo("𝒜 b");
        assertThat(PinYaml.name("a+b=c*d/e@f$g%h^i!j?k~l|m;n<o>p[q]r{s}t`u")).isEqualTo("abcdefghijklmnopqrstu");
        assertThat(PinYaml.name("a\"b#c:d")).isEqualTo("abcd");
    }

    @Test
    void aNameIsCutToSixtyCharactersAndTrimmed() {
        assertThat(PinYaml.name("x".repeat(61))).isEqualTo("x".repeat(60));
        assertThat(PinYaml.name("x".repeat(59) + " yyyy")).as("a trailing space is trimmed after the cut")
            .isEqualTo("x".repeat(59));
        assertThat(PinYaml.name("  padded  ")).isEqualTo("padded");
        assertThat(PinYaml.name("𝒜".repeat(61))).as("counted in characters, not code units")
            .isEqualTo("𝒜".repeat(60));
    }

    @Test
    void theCutCountsWhatIsKeptNotWhatIsDropped() {
        assertThat(PinYaml.name("#".repeat(100) + "x".repeat(60))).isEqualTo("x".repeat(60));
    }

    @Test
    void anEmptyNameIsEmptyAndANameWithNothingLeftIsFlagged() {
        assertThat(PinYaml.name("")).isEmpty();
        assertThat(PinYaml.name("   ")).isEqualTo(PinYaml.NO_NAME);
        assertThat(PinYaml.name(" ")).isEqualTo("(no printable name)");
        assertThat(PinYaml.NAME_MAX).isEqualTo(60);
    }

    @Test
    void theOneLinePinIsTheKeyAndTheQuotedId() {
        assertThat(PinYaml.line("lounge", LOUNGE_ID)).isEqualTo("lounge: \"0123456789abcdef\"");
        assertThat(parse(PinYaml.line("lounge", LOUNGE_ID))).isEqualTo(map("lounge", LOUNGE_ID));
    }

    @Test
    void theOneLinePinIsEmptyForAKeyOrAnIdThatFailsItsCheck() {
        assertThat(PinYaml.line("Lounge", LOUNGE_ID)).isEmpty();
        assertThat(PinYaml.line("lounge", "")).isEmpty();
        assertThat(PinYaml.line("lounge", "xyz")).isEmpty();
        assertThat(PinYaml.line("lounge", LOUNGE_ID + "0")).isEmpty();
        assertThat(PinYaml.line("a: b", LOUNGE_ID)).isEmpty();
    }

    @Test
    void theChooseLineIsAYamlCommentThatParsesToNothing() {
        assertThat(PinYaml.chooseLine(CHOOSE_ID)).isEqualTo("# choose_a_key: \"ffeeddccbbaa9988\"");
        assertThat(parse(PinYaml.chooseLine(CHOOSE_ID))).isNull();
        assertThat(PinYaml.chooseLine("bad")).isEmpty();
        assertThat(PinYaml.chooseLine("")).isEmpty();
    }

    @Test
    void theHouseholdLineIsTheKeyAndTheQuotedId() {
        assertThat(PinYaml.householdLine(RADIO_ID)).isEqualTo("household: \"00112233445566ff\"");
        assertThat(parse(PinYaml.householdLine(RADIO_ID))).isEqualTo(map("household", RADIO_ID));
        assertThat(PinYaml.householdLine("bad")).isEmpty();
        assertThat(PinYaml.householdLine("")).isEmpty();
    }

    @Test
    void theRecordsRefuseNulls() {
        assertThatThrownBy(() -> new PinYaml.Pin(null, "x", "x")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PinYaml.Pin("x", null, "x")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PinYaml.Pin("x", "x", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PinYaml.Group(null, List.of(), List.of()))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PinYaml.Block(null, 0)).isInstanceOf(NullPointerException.class);
    }
}
