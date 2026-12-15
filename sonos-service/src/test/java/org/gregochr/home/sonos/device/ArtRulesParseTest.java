package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link ArtRules#parse}: the one decision that says whether a reference has art, speaker or outside. */
class ArtRulesParseTest {

    private static final OutsideHost ART = new OutsideHost("art.example.com");
    private static final String URL = "https://art.example.com/a/b.png?x=%2F";
    private static final ArtShape.Outside OUTSIDE = new ArtShape.Outside(
        new OutsideTarget(ART, new OutsidePath("/a/b.png?x=%2F")));

    @Test
    void anOutsideReferenceParsesToTheOutsideTargetUnderAny() {
        assertThat(ArtRules.defaults().parse(URL)).contains(OUTSIDE);
    }

    @Test
    void aSpeakerPathAndASpeakerUrlStayTheSpeakerTargetsWhateverTheSwitch() {
        for (OutsideMode mode : OutsideMode.values()) {
            ArtRules rules = new ArtRules(mode, Set.of());

            assertThat(rules.parse("/getaa?s=1")).containsInstanceOf(ArtShape.Relative.class);
            assertThat(rules.parse("http://192.0.2.7:1400/getaa?s=1")).containsInstanceOf(ArtShape.Absolute.class);
        }
    }

    @Test
    void withTheSwitchOffAnOutsideReferenceIsNoArt() {
        assertThat(new ArtRules(OutsideMode.OFF, Set.of(ART)).parse(URL)).isEmpty();
    }

    @Test
    void listedAllowsOnlyTheNamedHostsAndAnEmptyListAllowsNone() {
        assertThat(new ArtRules(OutsideMode.LISTED, Set.of(ART)).parse(URL)).contains(OUTSIDE);
        assertThat(new ArtRules(OutsideMode.LISTED, Set.of(new OutsideHost("other.example.com"))).parse(URL))
            .isEmpty();
        assertThat(new ArtRules(OutsideMode.LISTED, Set.of()).parse(URL)).isEmpty();
    }

    @Test
    void aNullReferenceIsNoArt() {
        assertThat(ArtRules.defaults().parse(null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://art.example.com/a.png", "https://127.0.0.1/a", "https://localhost/a",
        "https://art.example.com/a/../b", "ftp://art.example.com/a", "", "not a url"})
    void whatTheSpeakerRulesAndTheOutsideRulesBothRefuseIsNoArt(String text) {
        assertThat(ArtRules.defaults().parse(text)).isEmpty();
    }

    @Test
    void theOutsideTargetHidesItsHostAndPathInItsText() {
        assertThat(OUTSIDE).hasToString("Outside[redacted]");
    }

    @Test
    void anOutsideTargetNeedsATarget() {
        assertThatThrownBy(() -> new ArtShape.Outside(null)).isInstanceOf(NullPointerException.class);
    }
}
