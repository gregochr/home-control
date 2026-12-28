package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.ItemValue;
import org.junit.jupiter.api.Test;

/** What one occurrence says of the cuts gathered into it. */
class RadioBatchTest {

    private static final Instant NOON = Instant.parse("2026-12-28T12:00:00Z");

    private final RadioBatch batch = new RadioBatch("id-1");

    private static RadioCuts.Group group(String player, ItemValue item, String favourite) {
        return new RadioCuts.Group(new PlayerId(player), List.of(player),
            item, favourite);
    }

    private void add(long tick, Instant at) {
        batch.add(tick, at, Duration.ofSeconds(1), Boolean.TRUE, List.of());
    }

    @Test
    void itBeganWithTheEarliestTickAndItsLatestIsTheLatestOneWhateverOrderTheyComeIn() {
        // A ticker may read below zero.
        add(-100, NOON);
        assertThat(batch.occurrence().startedAt()).isEqualTo(NOON);
        assertThat(batch.latest()).isEqualTo(NOON);
        assertThat(batch.latestTick()).isEqualTo(-100);

        add(-150, NOON.minusSeconds(50));
        add(-60, NOON.plusSeconds(40));

        assertThat(batch.occurrence().startedAt()).isEqualTo(NOON.minusSeconds(50));
        assertThat(batch.latest()).isEqualTo(NOON.plusSeconds(40));
        assertThat(batch.latestTick()).isEqualTo(-60);
    }

    @Test
    void ofTwoCutsAtTheSameTickTheFirstToComeGivesTheTime() {
        add(100, NOON);

        // The wall clock was set on between the two.
        add(100, NOON.plusSeconds(3_600));

        assertThat(batch.occurrence().startedAt()).isEqualTo(NOON);
        assertThat(batch.latest()).isEqualTo(NOON);
    }

    @Test
    void theFirstGroupThatHasAnItemAndAFavouriteGivesThem() {
        ItemValue first = new ItemValue("global-player", "station", "heart");
        ItemValue other = new ItemValue("global-player", "station", "smooth");
        batch.add(1, NOON, null, null, List.of(group("RINCON_00000000000101400", null, null),
            group("RINCON_00000000000201400", first, "heart"),
            group("RINCON_00000000000301400", other, "smooth")));

        assertThat(batch.occurrence().item()).isEqualTo(first);
        assertThat(batch.occurrence().favourite()).isEqualTo("heart");
    }

    @Test
    void withCutsDroppedNothingIsSaidOfWhetherTheyWereHeard() {
        add(100, NOON);

        batch.drop(2, 110, NOON.plusSeconds(10), 120, NOON.plusSeconds(20));

        assertThat(batch.occurrence().hidden()).isNull();
        assertThat(batch.occurrence().durationMs()).isNull();
        assertThat(batch.occurrence().count()).isEqualTo(3);
    }
}
