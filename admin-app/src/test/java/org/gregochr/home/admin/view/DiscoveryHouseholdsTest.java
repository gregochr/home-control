package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;

/** The household lines of the Discovery page, and the words of the reasons that name a household. */
class DiscoveryHouseholdsTest {

    private static final String NO_STATE = "{\"resources\":{}}";
    private static final String BED_ID = "fedcba9876543210";
    private static final String RADIO_ID = "00112233445566ff";
    private static final String OTHER_ID = "ffeeddccbbaa9988";

    private static DiscoveryPage sonos(String catalogue) {
        return DiscoveryPage.of(Reads.of(NO_STATE, catalogue, NO_STATE, "{}"));
    }

    private static DiscoverySection section(DiscoveryPage page, String id) {
        return page.sections().stream().filter(section -> section.sectionId().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void severalHouseholdsAreChosenByReplacingTheHouseholdLineAndAStaleOneIsSaidSo() {
        DiscoverySection several = section(sonos("{\"households\":[{\"id\":\"" + RADIO_ID
            + "\",\"chosen\":true},{\"id\":\"" + OTHER_ID + "\"}]}"), "sonos-discovery");
        DiscoverySection stale = section(sonos("{\"households\":[{\"id\":\"" + RADIO_ID
            + "\",\"chosen\":false}],\"unresolved\":[{\"kind\":\"household\",\"reason\":\"pin-unmatched\"}]}"),
            "sonos-discovery");
        DiscoverySection none = section(sonos("{\"unresolved\":[{\"kind\":\"household\","
            + "\"reason\":\"pin-unmatched\"}]}"), "sonos-discovery");

        assertThat(several.sectionHouseholdsTitle()).isEqualTo("Several households were found");
        assertThat(stale.sectionHasHouseholds()).isTrue();
        assertThat(stale.sectionHouseholdsTitle()).isEqualTo("The household in the configuration was not found");
        assertThat(stale.sectionHouseholds()).containsExactly(new HouseholdLine(RADIO_ID,
            "household: \"" + RADIO_ID + "\""));
        assertThat(none.sectionHasHouseholds()).as("nothing to choose from").isFalse();
        assertThat(section(sonos("{\"households\":[{\"id\":\"" + RADIO_ID + "\"}],\"unresolved\":["
            + "{\"kind\":\"rooms\",\"id\":\"" + BED_ID + "\",\"reason\":\"pin-unmatched\",\"key\":\"x\"}]}"),
            "sonos-discovery").sectionHasHouseholds()).as("an unmatched room pin is not a household").isFalse();
    }

    @Test
    void onlyAHouseholdSettingThatMatchedNothingAddsTheHouseholdLinesToASingleHousehold() {
        DiscoverySection ambiguous = section(sonos("{\"households\":[{\"id\":\"" + RADIO_ID
            + "\"}],\"unresolved\":[{\"kind\":\"household\",\"reason\":\"ambiguous\"}]}"), "sonos-discovery");

        assertThat(ambiguous.sectionHasHouseholds()).isFalse();
    }

    @Test
    void theHouseholdReasonsHaveTheirOwnWordsAndAFix() {
        assertThat(Reasons.of("household", "ambiguous")).isEqualTo(new Reasons.Words(
            "Several households were found and none is chosen, so no room has a key.",
            "Choose one with a household line below."));
        assertThat(Reasons.of("household", "pin-unmatched").why()).isEqualTo("No household has the id this setting "
            + "names.");
        assertThat(Reasons.of("household", "pin-unmatched").fix()).contains("household");
        assertThat(Reasons.of("rooms", "pin-unmatched").why()).isEqualTo("No device has the id this pin names.");
        assertThat(Reasons.of("household", "collision").why()).startsWith("Two devices");
        assertThat(Reasons.isUnmatchedPin("pin-unmatched")).isTrue();
        assertThat(Reasons.isUnmatchedPin("collision")).isFalse();
    }

    @Test
    void onlyThePinUnmatchedCollisionAndNoKeyReasonsAreWrittenByTheBlock() {
        assertThat(Reasons.inBlock("pin-unmatched")).isTrue();
        assertThat(Reasons.inBlock("collision")).isTrue();
        assertThat(Reasons.inBlock("no-key")).isTrue();
        assertThat(Reasons.inBlock("no-group")).isFalse();
        assertThat(Reasons.inBlock("no-room")).isFalse();
        assertThat(Reasons.inBlock("ambiguous")).isFalse();
    }
}
