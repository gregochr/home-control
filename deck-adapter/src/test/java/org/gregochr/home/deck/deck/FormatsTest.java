package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** How values are written: booleans, whole percentages and cleaned, cut text. */
class FormatsTest {

    @Test
    void booleansAreOneAndZero() {
        assertThat(Formats.bool(true)).isEqualTo("1");
        assertThat(Formats.bool(false)).isEqualTo("0");
    }

    @Test
    void aPercentageRoundsHalfUp() {
        assertThat(Formats.percent(40.5)).isEqualTo("41");
        assertThat(Formats.percent(40.49)).isEqualTo("40");
        assertThat(Formats.percent(0.5)).isEqualTo("1");
        assertThat(Formats.percent(99.5)).isEqualTo("100");
    }

    @Test
    void aPercentageIsHeldToZeroToOneHundred() {
        assertThat(Formats.percent(-12.0)).isEqualTo("0");
        assertThat(Formats.percent(100.4)).isEqualTo("100");
        assertThat(Formats.percent(250.0)).isEqualTo("100");
        assertThat(Formats.percent(1e30)).isEqualTo("100");
        assertThat(Formats.percent(-5)).isEqualTo("0");
        assertThat(Formats.percent(101)).isEqualTo("100");
        assertThat(Formats.percent(100)).isEqualTo("100");
        assertThat(Formats.percent(0)).isEqualTo("0");
        assertThat(Formats.percent(37)).isEqualTo("37");
    }

    @Test
    void textLosesControlCharactersAndBidirectionalOverrides() {
        assertThat(Formats.text("a\u0000b\nc\u202ed\u2066e")).isEqualTo("abcde");
    }

    @Test
    void textLosesEveryCommandSubstitutionEvenOneFormedByRemovingAnother() {
        assertThat(Formats.text("x$(custom:y)z")).isEqualTo("xcustom:y)z");
        assertThat(Formats.text("$$((a")).doesNotContain("$(");
        assertThat(Formats.text("$(")).isEmpty();
    }

    @Test
    void textIsCutToFortyCodePointsWithoutSplittingASurrogatePair() {
        String thirtyNine = "a".repeat(39);

        assertThat(Formats.text("b".repeat(60))).hasSize(40);
        assertThat(Formats.text(thirtyNine + "😀b")).isEqualTo(thirtyNine + "😀");
        assertThat(Formats.text(thirtyNine + "😀")).hasSize(41);
    }

    @Test
    void anEnDashAndOtherNonAsciiTextSurvive() {
        assertThat(Formats.text("Band – Song ▶")).isEqualTo("Band – Song ▶");
    }

    @Test
    void nullTextIsEmpty() {
        assertThat(Formats.text(null)).isEmpty();
    }
}
