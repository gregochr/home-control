package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.relay.Cut;
import org.junit.jupiter.api.Test;

/** When the latest cut began, as the totals give it: ordered by the ticker, never by the wall clock. */
class RadioCutsClockTest extends RadioCutsBench {

    /** A ticker that reads below zero, as one may. */
    private final ManualTicker low = new ManualTicker(-3_600_000_000_000L);
    private final AtomicReference<Duration> setOn = new AtomicReference<>(Duration.ZERO);
    private final long from = low.getAsLong();
    private final RadioCuts clocked = new RadioCuts(source(), speaker -> Optional.ofNullable(groups.get(speaker)),
        tell(), new RadioEvidence(low), low, this::wallNow, () -> "id-" + ++ids);

    private Instant wallNow() {
        return BEGAN.plusNanos(low.getAsLong() - from).plus(setOn.get());
    }

    private long tickOf(int seconds) {
        return from + Duration.ofSeconds(seconds).toNanos();
    }

    private void moveTo(int seconds) {
        low.advance(Duration.ofNanos(tickOf(seconds) - low.getAsLong()));
        clocked.tick();
    }

    private void begins(long station, int started) {
        open.add(new Cut(station, station, tickOf(started), OptionalLong.empty(), true, Set.of(LOUNGE)));
    }

    private void over(long station, int started, int ended) {
        open.removeIf(cut -> cut.station().equals(station));
        this.ended.add(new Cut(station, station, tickOf(started), OptionalLong.of(tickOf(ended)), true,
            Set.of(LOUNGE)));
    }

    private Instant lastAt() {
        return totals.getLast().lastAt();
    }

    @Test
    void theLatestCutIsTheOneThatBeganLastThoughAnEarlierOneIsToldLater() {
        moveTo(20);
        begins(1, 10);
        begins(2, 5);
        moveTo(21);
        over(1, 10, 22);
        moveTo(27);
        assertThat(totals).hasSize(1);
        assertThat(lastAt()).isEqualTo(BEGAN.plusSeconds(10));

        over(2, 5, 30);
        moveTo(35);

        assertThat(totals).hasSize(2);
        assertThat(lastAt()).isEqualTo(BEGAN.plusSeconds(10));

        begins(3, 40);
        moveTo(41);
        over(3, 40, 42);
        moveTo(48);

        assertThat(totals).hasSize(3);
        assertThat(lastAt()).isEqualTo(BEGAN.plusSeconds(40));
    }

    @Test
    void aWallClockSetOnBetweenDoesNotMoveItForACutThatBeganAtTheSameTick() {
        moveTo(20);
        begins(1, 10);
        moveTo(21);
        setOn.set(Duration.ofHours(1));
        begins(2, 10);
        moveTo(22);
        over(1, 10, 23);
        moveTo(28);
        assertThat(lastAt()).isEqualTo(BEGAN.plusSeconds(10));

        over(2, 10, 30);
        moveTo(35);

        assertThat(totals).hasSize(2);
        assertThat(cuts.getLast().startedAt()).isEqualTo(BEGAN.plusSeconds(10).plus(Duration.ofHours(1)));
        assertThat(lastAt()).isEqualTo(BEGAN.plusSeconds(10));
    }
}
