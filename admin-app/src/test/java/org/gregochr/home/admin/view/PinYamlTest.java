package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.gregochr.home.admin.testing.SpringYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The YAML the Discovery page offers is checked by reading it the way the services read {@code config.yaml}: with
 * Spring Boot's YAML loader and {@code Binder} ({@link SpringYaml}), never by comparing text alone and never with a
 * bare SnakeYAML load. The bound maps must have exactly the expected keys and values, whatever a key or a device's
 * name holds.
 */
class PinYamlTest {

    private static final String LOUNGE_ID = "0123456789abcdef";
    private static final String BED_ID = "fedcba9876543210";
    private static final String RADIO_ID = "00112233445566ff";
    private static final String CHOOSE_ID = "ffeeddccbbaa9988";
    private static final String OTHER_ID = "8899aabbccddeeff";

    /** What Spring binds {@code pins:} of a block to. */
    private static Map<String, Map<String, String>> bound(PinYaml.Block block) {
        return SpringYaml.pins(block.text(), "pins");
    }

    private static Map<String, String> map(String... keysAndValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static PinYaml.Group rooms(PinYaml.Pin... pins) {
        return new PinYaml.Group("rooms", List.of(pins), List.of());
    }

    private static PinYaml.Pin pin(String key, String id) {
        return new PinYaml.Pin(key, id, "");
    }

    @Test
    void theBlockBindsToExactlyTheKeysAndIdsGiven() {
        PinYaml.Block block = PinYaml.block(List.of(
            new PinYaml.Group("rooms", List.of(new PinYaml.Pin("lounge", LOUNGE_ID, "Lounge"),
                new PinYaml.Pin("bed1", BED_ID, "Bedroom")), List.of()),
            new PinYaml.Group("favourites", List.of(new PinYaml.Pin("radio_one", RADIO_ID, "Radio One")),
                List.of())));

        assertThat(block.dropped()).isZero();
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID, "bed1", BED_ID),
            "favourites", map("radio_one", RADIO_ID)));
    }

    @Test
    void theBlockIsWrittenReadyToGoUnderItsServiceWithNamesAsTrailingComments() {
        PinYaml.Block block = PinYaml.block(List.of(
            new PinYaml.Group("rooms", List.of(new PinYaml.Pin("lounge", LOUNGE_ID, "Lounge"),
                new PinYaml.Pin("bed1", BED_ID, "")), List.of(CHOOSE_ID)),
            new PinYaml.Group("favourites", List.of(), List.of())));

        assertThat(block.text()).isEqualTo("""
              pins:
                rooms:
                  "lounge": "0123456789abcdef"  # Lounge
                  "bed1": "fedcba9876543210"
                  # choose_a_key: "ffeeddccbbaa9988"
                favourites:
            """);
    }

    @Test
    void aKindWithNothingInItHasNoValueSoAPinTypedUnderItIsValid() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms", List.of(), List.of()),
            new PinYaml.Group("favourites", List.of(), List.of())));

        assertThat(block.dropped()).isZero();
        assertThat(block.text()).isEqualTo("  pins:\n    rooms:\n    favourites:\n");
        assertThat(bound(block)).isEqualTo(Map.of("rooms", Map.of(), "favourites", Map.of()));
        assertThat(PinYaml.block(List.of()).text()).isEqualTo("  pins:\n");
    }

    @Test
    void anEntryWithNoKeyIsACommentUnderItsKind() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms", List.of(), List.of(CHOOSE_ID))));

        assertThat(block.text()).isEqualTo("""
              pins:
                rooms:
                  # choose_a_key: "ffeeddccbbaa9988"
            """);
        assertThat(bound(block)).isEqualTo(Map.of("rooms", Map.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"on", "off", "yes", "no", "true", "false", "null", "y", "n"})
    void aKeyThatYaml11ReadsAsABooleanOrNullIsQuotedAndStaysText(String key) {
        PinYaml.Block block = PinYaml.block(List.of(rooms(pin(key, LOUNGE_ID))));

        assertThat(block.text()).contains("\"" + key + "\": \"" + LOUNGE_ID + "\"");
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map(key, LOUNGE_ID)));
        assertThat(SpringYaml.strings("k:\n  " + PinYaml.line(key, LOUNGE_ID), "k")).isEqualTo(map(key, LOUNGE_ID));
    }

    @Test
    void severalSuchKeysInOneKindAreEachTheirOwnKeyAndTheServiceCanStart() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(pin("on", "0000000000000001"), pin("yes", "0000000000000002"),
            pin("off", "0000000000000003"), pin("no", "0000000000000004"), pin("true", "0000000000000005"),
            pin("false", "0000000000000006"), pin("null", "0000000000000007"), pin("y", "0000000000000008"),
            pin("n", "0000000000000009"))));

        assertThat(block.dropped()).isZero();
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("on", "0000000000000001", "yes", "0000000000000002",
            "off", "0000000000000003", "no", "0000000000000004", "true", "0000000000000005", "false",
            "0000000000000006", "null", "0000000000000007", "y", "0000000000000008", "n", "0000000000000009")));
    }

    @Test
    void anUnquotedKeyLikeOnWouldHaveBeenTheKeyTrueAndTwoOfThemAreADuplicate() {
        assertThat(SpringYaml.strings("k:\n  on: \"" + LOUNGE_ID + "\"", "k")).containsOnlyKeys("true");
        assertThatThrownBy(() -> SpringYaml.binder("k:\n  on: \"" + LOUNGE_ID + "\"\n  yes: \"" + BED_ID + "\""))
            .hasStackTraceContaining("duplicate key");
    }

    @Test
    void aKeyOrAnIdThatFailsItsCheckIsLeftOutAndCounted() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(
            pin("lounge", LOUNGE_ID),
            pin("Bad Key", BED_ID),
            pin("a: b", BED_ID),
            pin("x\ny", BED_ID),
            pin("", BED_ID),
            pin("1abc", BED_ID),
            pin("k".repeat(33), BED_ID),
            pin("ok_key", "not an id"),
            pin("ok_two", "0123456789ABCDEF"),
            pin("ok_three", ""),
            pin("ok_four", BED_ID + "\n"),
            pin("ok_five", "\"" + BED_ID))));

        assertThat(block.dropped()).isEqualTo(11);
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID)));
    }

    @Test
    void anIdThatIsNotWellFormedIsNotWrittenAsAChooseComment() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms", List.of(),
            List.of(CHOOSE_ID, "bad id", "", CHOOSE_ID.toUpperCase(Locale.ROOT)))));

        assertThat(block.dropped()).isEqualTo(3);
        assertThat(block.text()).contains("# choose_a_key: \"" + CHOOSE_ID + "\"").doesNotContain("bad id");
        assertThat(bound(block)).isEqualTo(Map.of("rooms", Map.of()));
    }

    @Test
    void aKeyOrAnIdThatRepeatsIsWrittenOnceAndTheRepeatCounted() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(
            pin("lounge", LOUNGE_ID),
            pin("lounge", BED_ID),
            pin("bed1", LOUNGE_ID),
            pin("bed2", BED_ID))));

        assertThat(block.dropped()).isEqualTo(2);
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID, "bed2", BED_ID)));
    }

    @Test
    void aRepeatedKeyDoesNotUseUpTheIdOfThePinThatFollowsIt() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(pin("lounge", LOUNGE_ID), pin("lounge", BED_ID),
            pin("bed1", BED_ID))));

        assertThat(block.dropped()).isEqualTo(1);
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID, "bed1", BED_ID)));
    }

    @Test
    void theSameKeyInTwoKindsIsNotARepeat() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(pin("lounge", LOUNGE_ID)),
            new PinYaml.Group("zones", List.of(pin("lounge", LOUNGE_ID)), List.of())));

        assertThat(block.dropped()).isZero();
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID), "zones",
            map("lounge", LOUNGE_ID)));
    }

    @Test
    void aPinThatMatchesNothingNowIsKeptAndMarkedSoReplacingTheBlockLosesNone() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms",
            List.of(new PinYaml.Pin("lounge", LOUNGE_ID, "Lounge")), List.of(pin("attic", BED_ID)), List.of())));

        assertThat(block.dropped()).isZero();
        assertThat(block.text()).isEqualTo("""
              pins:
                rooms:
                  "lounge": "0123456789abcdef"  # Lounge
                  "attic": "fedcba9876543210"  # matched nothing when this page was read
            """);
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID, "attic", BED_ID)));
    }

    @Test
    void withTheBridgeOffEveryPinIsUnmatchedAndTheBlockReproducesEachOfThem() {
        PinYaml.Block block = PinYaml.block(List.of(
            new PinYaml.Group("rooms", List.of(), List.of(pin("lounge", LOUNGE_ID), pin("on", BED_ID)), List.of()),
            new PinYaml.Group("zones", List.of(), List.of(pin("guest", RADIO_ID)), List.of()),
            new PinYaml.Group("scenes", List.of(), List.of(), List.of()),
            new PinYaml.Group("lights", List.of(), List.of(pin("lamp", OTHER_ID)), List.of(CHOOSE_ID))));

        assertThat(block.dropped()).isZero();
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID, "on", BED_ID),
            "zones", map("guest", RADIO_ID), "scenes", Map.of(), "lights", map("lamp", OTHER_ID)));
    }

    @Test
    void anUnmatchedPinWhoseKeyOrIdIsAlreadyPinnedIsACommentThatSaysSo() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms",
            List.of(pin("lounge", LOUNGE_ID)),
            List.of(pin("lounge", BED_ID), pin("other", LOUNGE_ID), pin("attic", RADIO_ID), pin("attic", OTHER_ID),
                pin("cellar", RADIO_ID)),
            List.of())));

        assertThat(block.dropped()).isZero();
        assertThat(block.text()).isEqualTo("""
              pins:
                rooms:
                  "lounge": "0123456789abcdef"
                  # "lounge": "fedcba9876543210"  # not kept: its key or id is already pinned above
                  # "other": "0123456789abcdef"  # not kept: its key or id is already pinned above
                  "attic": "00112233445566ff"  # matched nothing when this page was read
                  # "attic": "8899aabbccddeeff"  # not kept: its key or id is already pinned above
                  # "cellar": "00112233445566ff"  # not kept: its key or id is already pinned above
            """);
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID, "attic", RADIO_ID)));
    }

    @Test
    void anUnmatchedPinWithAKeyOrIdThatFailsItsCheckIsLeftOutAndCounted() {
        PinYaml.Block block = PinYaml.block(List.of(new PinYaml.Group("rooms", List.of(),
            List.of(pin("", LOUNGE_ID), pin("Bad Key", LOUNGE_ID), pin("attic", "xyz"), pin("cellar", BED_ID)),
            List.of())));

        assertThat(block.dropped()).isEqualTo(3);
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("cellar", BED_ID)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Evil\nbed1: \"0000000000000000\"", "Evil\rbed1: \"0000000000000000\"",
        "Evil\u0085bed1: \"0000000000000000\"", "Evil\u2028bed1: \"0000000000000000\"",
        "Evil\u2029bed1: \"0000000000000000\"", "Evil\u200ebed1", "Evil\u202ebed1", "Evil\ufeffbed1",
        "Evil # more", "Evil: more", "Evil \" more", "Evil\u0000more", "Evil\tmore", "Evil\u00a0more",
        "Evil\u2003more", "- Evil\n  - more", "{x: y}", "[a, b]", "a: &anchor b", "!!python/object x", "x\n---\ny",
        "x\n...\ny", "%YAML 1.1", "\\u2028", "<script>alert(1)</script>", "{{x}}", "${x}", "Evil \ud83d\ude00 more"})
    void aHostileNameStaysInsideItsCommentAndTheBindingIsUnchanged(String hostile) {
        List<PinYaml.Group> groups = List.of(new PinYaml.Group("rooms", List.of(
            new PinYaml.Pin("lounge", LOUNGE_ID, hostile), new PinYaml.Pin("bed1", BED_ID, hostile)),
            List.of(CHOOSE_ID)));

        PinYaml.Block block = PinYaml.block(groups);

        assertThat(block.dropped()).isZero();
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID, "bed1", BED_ID)));
        List<String> lines = block.text().lines().toList();
        assertThat(lines).as("a name adds no line").hasSize(5);
        assertThat(lines.get(2)).startsWith("      \"lounge\": \"" + LOUNGE_ID + "\"  # ");
        assertThat(lines.get(3)).startsWith("      \"bed1\": \"" + BED_ID + "\"  # ");
        assertThat(block.text()).doesNotContain("\r").doesNotContain("\u0085").doesNotContain("\u2028")
            .doesNotContain("\u2029");
        assertThat(lines.get(2).substring(lines.get(2).indexOf('#') + 1)).doesNotContain("#").doesNotContain(":")
            .doesNotContain("\"");
    }

    @Test
    void aNameMadeOnlyOfStrippedCharactersReadsNoPrintableName() {
        PinYaml.Block block = PinYaml.block(List.of(rooms(new PinYaml.Pin("lounge", LOUNGE_ID, "\u2003\u200e#:\"\n"),
            new PinYaml.Pin("bed1", BED_ID, "   "))));

        assertThat(block.text()).contains("\"lounge\": \"" + LOUNGE_ID + "\"  # (no printable name)\n")
            .contains("\"bed1\": \"" + BED_ID + "\"  # (no printable name)\n");
        assertThat(bound(block)).isEqualTo(Map.of("rooms", map("lounge", LOUNGE_ID, "bed1", BED_ID)));
    }

    @Test
    void theAllowListKeepsLettersDigitsSpacesAndEightPunctuationCharacters() {
        String allowed = "Caf\u00e9 (Zone 1), John's - A_B.C & D";
        assertThat(PinYaml.name("Lounge")).isEqualTo("Lounge");
        assertThat(PinYaml.name(allowed)).isEqualTo(allowed);
        assertThat(PinYaml.name("\u30ea\u30d3\u30f3\u30b0 2")).isEqualTo("\u30ea\u30d3\u30f3\u30b0 2");
        assertThat(PinYaml.name("\ud835\udc9c b")).as("a letter outside the basic plane")
            .isEqualTo("\ud835\udc9c b");
        assertThat(PinYaml.name("a+b=c*d/e@f$g%h^i!j?k~l|m;n<o>p[q]r{s}t`u")).isEqualTo("abcdefghijklmnopqrstu");
        assertThat(PinYaml.name("a\"b#c:d")).isEqualTo("abcd");
    }

    @Test
    void aNameIsCutToSixtyCharactersAndTrimmed() {
        assertThat(PinYaml.name("x".repeat(61))).isEqualTo("x".repeat(60));
        assertThat(PinYaml.name("x".repeat(59) + " yyyy")).as("a trailing space is trimmed after the cut")
            .isEqualTo("x".repeat(59));
        assertThat(PinYaml.name("  padded  ")).isEqualTo("padded");
        assertThat(PinYaml.name("\ud835\udc9c".repeat(61))).as("counted in characters, not code units")
            .isEqualTo("\ud835\udc9c".repeat(60));
    }

    @Test
    void theCutCountsWhatIsKeptNotWhatIsDropped() {
        assertThat(PinYaml.name("#".repeat(100) + "x".repeat(60))).isEqualTo("x".repeat(60));
    }

    @Test
    void anEmptyNameIsEmptyAndANameWithNothingLeftIsFlagged() {
        assertThat(PinYaml.name("")).isEmpty();
        assertThat(PinYaml.name("   ")).isEqualTo(PinYaml.NO_NAME);
        assertThat(PinYaml.name(" ")).isEqualTo("(no printable name)");
        assertThat(PinYaml.NAME_MAX).isEqualTo(60);
    }

    @Test
    void theOneLinePinIsTheQuotedKeyAndTheQuotedId() {
        assertThat(PinYaml.line("lounge", LOUNGE_ID)).isEqualTo("\"lounge\": \"0123456789abcdef\"");
        assertThat(SpringYaml.strings("k:\n  " + PinYaml.line("lounge", LOUNGE_ID), "k"))
            .isEqualTo(map("lounge", LOUNGE_ID));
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
    void theChooseLineIsAYamlCommentThatBindsToNothing() {
        assertThat(PinYaml.chooseLine(CHOOSE_ID)).isEqualTo("# choose_a_key: \"ffeeddccbbaa9988\"");
        assertThat(SpringYaml.strings(PinYaml.chooseLine(CHOOSE_ID), "choose")).isEmpty();
        assertThat(PinYaml.chooseLine("bad")).isEmpty();
        assertThat(PinYaml.chooseLine("")).isEmpty();
    }

    @Test
    void theHouseholdLineIsTheKeyAndTheQuotedId() {
        assertThat(PinYaml.householdLine(RADIO_ID)).isEqualTo("household: \"00112233445566ff\"");
        assertThat(SpringYaml.text(PinYaml.householdLine(RADIO_ID), "household")).isEqualTo(RADIO_ID);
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
        assertThatThrownBy(() -> new PinYaml.Group("rooms", List.of(), null, List.of()))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PinYaml.Block(null, 0)).isInstanceOf(NullPointerException.class);
    }
}
