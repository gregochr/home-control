package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;

/**
 * What the Discovery block says it leaves out: an entry whose key or id cannot be written, and an entry the service
 * lists for a reason the block does not write (it may hide a pin the page cannot see).
 */
class DiscoveryLeftOutTest {

    private static final String NO_STATE = "{\"resources\":{}}";
    private static final String ID = "00112233445566ff";
    private static final String OTHER = "ffeeddccbbaa9988";
    private static final String BY_HAND = "): if config.yaml pins this one, keep that line by hand; this page cannot "
        + "see its key.";

    private static DiscoverySection sonos(String unresolved) {
        return DiscoveryPage.of(Reads.of(NO_STATE, "{\"unresolved\":[" + unresolved + "]}", NO_STATE, "{}"))
            .sections().stream().filter(section -> section.sectionId().equals("sonos-discovery")).findFirst()
            .orElseThrow();
    }

    private static DiscoverySection hue(String unresolved) {
        return DiscoveryPage.of(Reads.of(NO_STATE, "{}", NO_STATE, "{\"unresolved\":[" + unresolved + "]}"))
            .sections().stream().filter(section -> section.sectionId().equals("hue-discovery")).findFirst()
            .orElseThrow();
    }

    private static String entry(String kind, String id, String reason) {
        return "{\"kind\":\"" + kind + "\",\"id\":\"" + id + "\",\"reason\":\"" + reason + "\"}";
    }

    @Test
    void aSceneWhoseGroupIsGoneIsCountedAndNamedWithTheWordsToKeepItsLine() {
        DiscoverySection section = hue(entry("scenes", ID, "no-group"));

        assertThat(section.sectionHasYamlNote()).isTrue();
        assertThat(section.sectionYamlNote()).isEqualTo("1 entry was left out of this block, because the service "
            + "gave no key for it: scenes " + ID + " (no-group" + BY_HAND);
    }

    @Test
    void severalAreCountedAndEachIsNamedInOrder() {
        DiscoverySection section = hue(entry("scenes", ID, "no-group") + "," + entry("lights", OTHER, "odd"));

        assertThat(section.sectionYamlNote()).isEqualTo("2 entries were left out of this block, because the service "
            + "gave no key for them: scenes " + ID + " (no-group" + BY_HAND + " lights " + OTHER + " (odd" + BY_HAND);
    }

    @Test
    void anEntryWithNoIdOfAKindThePageDoesNotPinIsNamedWithNone() {
        DiscoverySection section = hue("{\"kind\":\"gadgets\",\"reason\":\"no-group\"}");

        assertThat(section.sectionYamlNote()).contains("gadgets none (no-group" + BY_HAND);
    }

    @Test
    void anEntryTheBlockWritesIsNotLeftOut() {
        DiscoverySection section = hue(entry("scenes", ID, "collision") + "," + entry("lights", OTHER, "no-key")
            + ",{\"kind\":\"lights\",\"id\":\"" + ID + "\",\"reason\":\"pin-unmatched\",\"key\":\"ghost\"}");

        assertThat(section.sectionHasYamlNote()).isFalse();
        assertThat(section.sectionYamlNote()).isEmpty();
    }

    @Test
    void aSettingIsNotAPinSoItIsNeverLeftOut() {
        DiscoverySection section = sonos("{\"kind\":\"household\",\"reason\":\"ambiguous\"},"
            + "{\"kind\":\"max-volume-per-room\",\"reason\":\"no-room\",\"key\":\"attic\"},"
            + "{\"kind\":\"default-coordinator\",\"reason\":\"no-room\"}");

        assertThat(section.sectionHasYamlNote()).isFalse();
        assertThat(section.sectionYamlNote()).isEmpty();
    }

    @Test
    void aKindOfThePageOwnPinsWithAReasonItDoesNotWriteIsLeftOutAndSoIsAKindItDoesNotKnow() {
        DiscoverySection known = sonos(entry("rooms", ID, "no-room"));
        DiscoverySection unknownKind = sonos(entry("gadgets", ID, "collision"));

        assertThat(known.sectionYamlNote()).contains("rooms " + ID + " (no-room" + BY_HAND);
        assertThat(unknownKind.sectionYamlNote()).contains("gadgets " + ID + " (collision" + BY_HAND);
    }

    @Test
    void theNoteJoinsWhatWasDroppedWithWhatWasNotWrittenAndCountsEach() {
        DiscoverySection section = hue(entry("lights", "not-an-id", "collision") + "," + entry("scenes", ID,
            "no-group"));

        assertThat(section.sectionHasYamlNote()).isTrue();
        assertThat(section.sectionYamlNote()).isEqualTo("1 entry was left out of this block: a key or an id the "
            + "service gave is not one a pin can use. Any pin you already have for it is not in this block: keep it "
            + "by hand. 1 entry was left out of this block, because the service gave no key for it: scenes " + ID
            + " (no-group" + BY_HAND);
    }
}
