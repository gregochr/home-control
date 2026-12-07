package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

class SmallRulesTest {

    @Test
    void anIdIsSixteenHexCharactersOfAHashOfTheHueId() {
        String id = HueIds.of("00000000-0000-4000-8000-000000000010");
        assertThat(id).hasSize(16).matches("[0-9a-f]{16}");
        assertThat(HueIds.of("00000000-0000-4000-8000-000000000010")).isEqualTo(id);
        assertThat(HueIds.of("00000000-0000-4000-8000-000000000011")).isNotEqualTo(id);
        assertThat(HueIds.isValid(id)).isTrue();
    }

    @Test
    void anUnavailableDigestIsAnIllegalState() {
        assertThatThrownBy(() -> HueIds.hash("NO-SUCH-DIGEST", "x")).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("NO-SUCH-DIGEST");
    }

    @Test
    void validityNeedsExactlySixteenLowerCaseHexCharacters() {
        assertThat(HueIds.isValid(null)).isFalse();
        assertThat(HueIds.isValid("0123456789ABCDEF")).isFalse();
        assertThat(HueIds.isValid("0123456789abcde")).isFalse();
        assertThat(HueIds.isValid("0123456789abcdef0")).isFalse();
    }

    @Test
    void pinsKnowTheirKindsAndNothingElse() {
        Pins pins = new Pins(java.util.Map.of("a", "1"), java.util.Map.of("b", "2"), java.util.Map.of("c", "3"),
            java.util.Map.of("d", "4"));
        assertThat(pins.of(HueKinds.ROOMS)).containsKey("a");
        assertThat(pins.of(HueKinds.ZONES)).containsKey("b");
        assertThat(pins.of(HueKinds.SCENES)).containsKey("c");
        assertThat(pins.of(HueKinds.LIGHTS)).containsKey("d");
        assertThat(pins.of(HueKinds.BRIDGE)).isEmpty();
        assertThat(pins.of(ResourceKind.of("other"))).isEmpty();
    }

    @Test
    void lightingKeepsWhatItIsGivenAndIsEmptyOtherwise() {
        Lighting lighting = new Lighting(true, 50.0, "x");
        assertThat(Lighting.from(lighting)).isSameAs(lighting);
        assertThat(Lighting.from("nope")).isSameAs(Lighting.EMPTY);
        assertThat(Lighting.from(null)).isSameAs(Lighting.EMPTY);
        assertThat(Lighting.ofOn(false)).isEqualTo(new Lighting(false, null, null));
    }

    @Test
    void theHomeStateStartsOfflineAndKeepsItsUnresolvedList() {
        HomeState initial = HomeState.initial();
        assertThat(initial.online()).isFalse();
        assertThat(initial.tlsFailed()).isFalse();
        assertThat(initial.on()).isNull();
        assertThat(initial.unresolved()).isEmpty();
        List<String> source = new java.util.ArrayList<>(List.of("a"));
        HomeState copy = new HomeState("id", true, false, true, source);
        source.add("b");
        assertThat(copy.unresolved()).containsExactly("a");
    }

    @Test
    void aGoneStateIsOfflineAndGone() {
        assertThat(GoneState.of("abc")).isEqualTo(new GoneState("abc", false, true));
    }

    @Test
    void theProblemsHaveTheirTypesAndStatuses() {
        assertThat(HueProblems.bridgeOffline().problem().type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(HueProblems.unknownResource().problem().type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        CommandRejectedException invalid = HueProblems.invalid("brightness must be above 0");
        assertThat(invalid.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
        assertThat(invalid.problem().detail()).isEqualTo("brightness must be above 0");
        Problem unknown = HueProblems.unknown("gone");
        assertThat(unknown.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(unknown.title()).isEqualTo("Unknown resource");
        assertThat(HueProblems.offline("x").type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(HueProblems.offline("x").title()).isEqualTo("Device offline");
    }

    @Test
    void anUnresolvedEntryIsLabelledByItsKeyIfPinnedAndByItsIdIfNot() {
        assertThat(new Catalogue.Unresolved("rooms", "abc", "collision", null).label()).isEqualTo("rooms/abc");
        assertThat(new Catalogue.Unresolved("rooms", "abc", "pin-unmatched", "lounge").label())
            .isEqualTo("rooms/lounge");
    }

    @Test
    void theHueKindsAreHueAndTheBridgeHome() {
        assertThat(HueKinds.SERVICE.value()).isEqualTo("hue");
        assertThat(HueKinds.HOME.identity()).isEqualTo("hue:bridge/home");
    }
}
