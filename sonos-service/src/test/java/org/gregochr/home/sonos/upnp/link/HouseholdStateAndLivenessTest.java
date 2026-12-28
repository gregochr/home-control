package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;

import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

class HouseholdStateAndLivenessTest {

    private final HouseholdState state = new HouseholdState();

    @Test
    void aNewStateHasFoundNothing() {
        HouseholdStatus status = state.status(0, Known.of(false), false);
        assertThat(status.discovery()).isEqualTo(Discovery.NONE);
        assertThat(status.choice()).isEqualTo(HouseholdChoice.NONE_FOUND);
        assertThat(status.households()).isEmpty();
        assertThat(status.chosen()).isNull();
        assertThat(state.chosen()).isNull();
        assertThat(state.confirmed()).isEmpty();
    }

    @Test
    void confirmedHouseholdsAreKeptAndShownOnlyHashedAndSorted() {
        state.confirm(Set.of(FakeIds.HOUSEHOLD_2));
        state.confirm(Set.of(FakeIds.HOUSEHOLD_1));
        assertThat(state.confirmed()).containsExactly(FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_2);
        HouseholdStatus status = state.status(3, Known.of(true), true);
        assertThat(status.households()).isSorted().containsExactlyInAnyOrder(
            HouseholdIds.hashed(FakeIds.HOUSEHOLD_1), HouseholdIds.hashed(FakeIds.HOUSEHOLD_2));
        assertThat(status.playersFound()).isEqualTo(3);
        assertThat(status.eventsSilent()).isTrue();
        assertThat(status.eventingOff()).isTrue();
    }

    @Test
    void theConfirmedSetReturnedIsACopy() {
        state.confirm(Set.of(FakeIds.HOUSEHOLD_1));
        state.confirmed().clear();
        assertThat(state.confirmed()).hasSize(1);
    }

    @Test
    void applyingASelectionSetsTheChoiceTheChosenHouseholdAndTheMethod() {
        state.apply(HouseholdSelection.select("", Set.of(FakeIds.HOUSEHOLD_1), null), Discovery.SSDP);
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
        HouseholdStatus status = state.status(1, Known.of(false), false);
        assertThat(status.choice()).isEqualTo(HouseholdChoice.CHOSEN);
        assertThat(status.chosen()).isEqualTo(HouseholdIds.hashed(FakeIds.HOUSEHOLD_1));
        assertThat(status.discovery()).isEqualTo(Discovery.SSDP);
        state.none();
        assertThat(state.status(1, Known.of(false), false).discovery()).isEqualTo(Discovery.NONE);
        assertThat(state.status(1, Known.of(false), false).chosen())
            .isEqualTo(HouseholdIds.hashed(FakeIds.HOUSEHOLD_1));
        assertThat(state.chosen()).isEqualTo(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void anIgnoredHouseholdIsFirstOnlyOnce() {
        assertThat(state.firstIgnored(FakeIds.HOUSEHOLD_2)).isTrue();
        assertThat(state.firstIgnored(FakeIds.HOUSEHOLD_2)).isFalse();
        assertThat(state.firstIgnored(FakeIds.HOUSEHOLD_1)).isTrue();
    }

    @Test
    void theLinkIsLiveUntilTheWindowHasPassedWithoutATick() {
        ManualClock clock = new ManualClock();
        LinkLiveness liveness = new LinkLiveness(clock.ticker(), Duration.ofMinutes(3));
        assertThat(liveness.check()).isEqualTo(Liveness.OK);
        clock.advance(Duration.ofMinutes(3));
        assertThat(liveness.check()).isEqualTo(Liveness.OK);
        clock.advance(Duration.ofMillis(1));
        assertThat(liveness.check().healthy()).isFalse();
        liveness.tick();
        assertThat(liveness.check()).isEqualTo(Liveness.OK);
    }
}
