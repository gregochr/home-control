package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.sonos.device.ArtSourceKey;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** One fetch per source at a time, and a map that cannot grow with the names a hostile favourite picks. */
class SourceSlotsTest {

    private static final ArtSourceKey ART = new ArtSourceKey.Host(new OutsideHost("art.example.com"));
    private static final ArtSourceKey OTHER = new ArtSourceKey.Host(new OutsideHost("other.example.com"));
    private static final ArtSourceKey PLAYER = new ArtSourceKey.Player(FakeIds.player(1));

    @Test
    void aSourceHasOnePermitAndAnotherSourceIsNotAffected() {
        SourceSlots slots = new SourceSlots(1);

        assertThat(slots.tryAcquire(ART)).isTrue();
        assertThat(slots.tryAcquire(ART)).isFalse();
        assertThat(slots.tryAcquire(OTHER)).isTrue();
        assertThat(slots.tryAcquire(PLAYER)).isTrue();
    }

    @Test
    void aReleasedPermitCanBeTakenAgain() {
        SourceSlots slots = new SourceSlots(1);
        slots.tryAcquire(ART);

        slots.release(ART);

        assertThat(slots.tryAcquire(ART)).isTrue();
    }

    @Test
    void theMapDropsAnEntryWhenItsLastPermitReturns() {
        SourceSlots slots = new SourceSlots(2);
        slots.tryAcquire(ART);
        slots.tryAcquire(ART);
        slots.tryAcquire(OTHER);
        assertThat(slots.sources()).isEqualTo(2);

        slots.release(ART);
        assertThat(slots.sources()).isEqualTo(2);
        slots.release(ART);
        slots.release(OTHER);

        assertThat(slots.sources()).isZero();
    }

    @Test
    void severalPermitsAreCountedPerSource() {
        SourceSlots slots = new SourceSlots(2);

        assertThat(slots.tryAcquire(ART)).isTrue();
        assertThat(slots.tryAcquire(ART)).isTrue();
        assertThat(slots.tryAcquire(ART)).isFalse();
    }

    @Test
    void releasingWhatWasNeverTakenIsAnError() {
        SourceSlots slots = new SourceSlots(1);

        assertThatThrownBy(() -> slots.release(ART)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theSlotsRefuseWhatCannotWork() {
        SourceSlots slots = new SourceSlots(1);

        assertThatThrownBy(() -> new SourceSlots(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> slots.tryAcquire(null)).isInstanceOf(NullPointerException.class);
    }
}
