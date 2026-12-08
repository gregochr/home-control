package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

class HouseholdSelectionTest {

    private static final String PIN_1 = HouseholdIds.hashed(FakeIds.HOUSEHOLD_1);
    private static final String PIN_2 = HouseholdIds.hashed(FakeIds.HOUSEHOLD_2);

    @Test
    void aHouseholdIsWantedWhenItIsTheChosenOneTheOneThePinNamesOrAnyWhenNothingIsSettled() {
        assertThat(HouseholdSelection.open("", null)).isTrue();
        assertThat(HouseholdSelection.open(null, null)).isTrue();
        assertThat(HouseholdSelection.open(PIN_1, null)).isFalse();
        assertThat(HouseholdSelection.open("", FakeIds.HOUSEHOLD_1)).isFalse();
        assertThat(HouseholdSelection.wanted("", null, FakeIds.HOUSEHOLD_1)).isTrue();
        assertThat(HouseholdSelection.wanted(null, null, FakeIds.HOUSEHOLD_2)).isTrue();
        assertThat(HouseholdSelection.wanted(PIN_1, null, FakeIds.HOUSEHOLD_1)).isTrue();
        assertThat(HouseholdSelection.wanted(PIN_1, null, FakeIds.HOUSEHOLD_2)).isFalse();
        assertThat(HouseholdSelection.wanted("", FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_1)).isTrue();
        assertThat(HouseholdSelection.wanted("", FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_2)).isFalse();
        // What was chosen earlier outranks the pin.
        assertThat(HouseholdSelection.wanted(PIN_2, FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_2)).isFalse();
    }

    @Test
    void nothingFoundChoosesNothing() {
        HouseholdSelection.Selection selection = HouseholdSelection.select("", List.of(), null);
        assertThat(selection.choice()).isEqualTo(HouseholdChoice.NONE_FOUND);
        assertThat(selection.chosen()).isNull();
    }

    @Test
    void theOnlyHouseholdFoundIsChosen() {
        HouseholdSelection.Selection selection = HouseholdSelection.select(null, List.of(FakeIds.HOUSEHOLD_1,
            FakeIds.HOUSEHOLD_1), null);
        assertThat(selection.choice()).isEqualTo(HouseholdChoice.CHOSEN);
        assertThat(selection.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(selection.ignored()).isEmpty();
    }

    @Test
    void severalHouseholdsWithNoPinAreAmbiguous() {
        HouseholdSelection.Selection selection = HouseholdSelection.select(" ", List.of(FakeIds.HOUSEHOLD_1,
            FakeIds.HOUSEHOLD_2), null);
        assertThat(selection.choice()).isEqualTo(HouseholdChoice.AMBIGUOUS);
        assertThat(selection.chosen()).isNull();
    }

    @Test
    void aPinChoosesTheHouseholdThatHashesToIt() {
        HouseholdSelection.Selection selection = HouseholdSelection.select(PIN_2, List.of(FakeIds.HOUSEHOLD_1,
            FakeIds.HOUSEHOLD_2), null);
        assertThat(selection.choice()).isEqualTo(HouseholdChoice.CHOSEN);
        assertThat(selection.chosen()).isEqualTo(FakeIds.HOUSEHOLD_2);
        assertThat(selection.ignored()).containsExactly(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void aPinThatMatchesNothingIsUnmatched() {
        HouseholdSelection.Selection selection = HouseholdSelection.select(PIN_1, List.of(FakeIds.HOUSEHOLD_2), null);
        assertThat(selection.choice()).isEqualTo(HouseholdChoice.PIN_UNMATCHED);
        assertThat(selection.chosen()).isNull();
        assertThat(selection.ignored()).isEmpty();
    }

    @Test
    void aPinWithNothingFoundIsUnmatched() {
        assertThat(HouseholdSelection.select(PIN_1, Set.of(), null).choice())
            .isEqualTo(HouseholdChoice.PIN_UNMATCHED);
    }

    @Test
    void onceChosenTheHouseholdIsFixedWhateverIsFoundLater() {
        HouseholdSelection.Selection selection = HouseholdSelection.select(PIN_2, List.of(FakeIds.HOUSEHOLD_1,
            FakeIds.HOUSEHOLD_2), FakeIds.HOUSEHOLD_1);
        assertThat(selection.choice()).isEqualTo(HouseholdChoice.CHOSEN);
        assertThat(selection.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(selection.ignored()).containsExactly(FakeIds.HOUSEHOLD_2);
    }

    @Test
    void aChosenHouseholdThatIsNoLongerFoundStaysChosen() {
        HouseholdSelection.Selection selection = HouseholdSelection.select("", List.of(), FakeIds.HOUSEHOLD_1);
        assertThat(selection.choice()).isEqualTo(HouseholdChoice.CHOSEN);
        assertThat(selection.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        assertThat(selection.ignored()).isEmpty();
    }
}
