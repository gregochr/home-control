package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** What a stamp of the command counts goes on saying: whether the group is as it was, and whether it was told. */
class ClaimTest {

    private final FakeSonos sonos = new FakeSonos();
    private final CommandCounts counts = new CommandCounts(sonos);

    private void grouped() {
        sonos.publish(Topologies.grouped(10, 1, 2));
    }

    @Test
    void aCommandThatSaysNothingOfWhatToPlayEndsTheStampAndNotTheClaim() {
        grouped();
        Claim claim = counts.unchanged(FakeIds.player(1));

        counts.accepted(List.of(FakeIds.player(2)));

        assertThat(claim.getAsBoolean()).isFalse();
        assertThat(claim.unsaid()).isTrue();
    }

    @Test
    void beingToldWhatToPlayEndsBoth() {
        grouped();
        Claim claim = counts.unchanged(FakeIds.player(1));

        counts.told(List.of(FakeIds.player(2)));

        assertThat(claim.getAsBoolean()).isFalse();
        assertThat(claim.unsaid()).isFalse();
    }

    @Test
    void aClaimHeldByAnotherRemembersWhatItsFirstRoomsAreToldAndItsNewOnesAreAsOfNow() {
        grouped();
        Claim claim = counts.unchanged(FakeIds.player(1));
        counts.accepted(List.of(FakeIds.player(1)));
        sonos.publish(Topologies.groups(20, new int[] {1}, new int[] {2}));
        counts.told(List.of(FakeIds.player(3)));
        Claim held = claim.heldBy(FakeIds.player(2));

        assertThat(held.getAsBoolean()).isTrue();
        assertThat(held.group()).containsExactly(FakeIds.player(2));

        counts.told(List.of(FakeIds.player(1)));

        assertThat(held.unsaid()).isFalse();
        assertThat(held.getAsBoolean()).isFalse();
    }

    @Test
    void aClaimForAPlayerInNoGroupIsNoClaim() {
        grouped();
        Claim claim = counts.unchanged(FakeIds.player(1));

        assertThat(claim.heldBy(FakeIds.player(9)).getAsBoolean()).isFalse();
        assertThat(counts.unchanged(FakeIds.player(9)).unsaid()).isFalse();
    }

    @Test
    void aBareClaimIsWhatItSupplies() {
        Claim claim = () -> false;

        assertThat(claim.unsaid()).isFalse();
        assertThat(claim.group()).isEmpty();
        assertThat(claim.heldBy(FakeIds.player(1))).isSameAs(claim);
    }
}
