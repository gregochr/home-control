package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.deck.events.HueHomeView;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.MirrorKit;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.events.SonosHomeView;
import org.gregochr.home.deck.events.View;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The grace period is measured on the monotonic ticker: a wall-clock step of an hour either way neither ends it at
 * once nor stretches it out.
 */
class UnresolvedKeysGraceStepTest {

    private static final Duration GRACE = Duration.ofSeconds(60);
    private static final Duration NANO = Duration.ofNanos(1);

    private final ManualClock clock = new ManualClock();
    private final ManualTicker ticker = new ManualTicker();
    private final Mirror hue = new Mirror(ServiceName.HUE, 100, service -> { });
    private final Mirror sonos = new Mirror(ServiceName.SONOS, 100, service -> { });
    private final Map<ServiceName, Mirror> mirrors = new EnumMap<>(Map.of(ServiceName.HUE, hue,
        ServiceName.SONOS, sonos));
    private final UnresolvedKeys keys;

    UnresolvedKeysGraceStepTest() {
        clock.coupleTicker(ticker);
        keys = new UnresolvedKeys(mirrors::get, service -> List.of("rooms/lounge"), ticker, GRACE);
    }

    private static Map<String, View> online() {
        return Map.of("bridge/home", new HueHomeView(true));
    }

    private void step(long seconds) {
        clock.jumpTo(clock.instant().plusSeconds(seconds));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aStepDoesNotMoveTheEndOfTheGrace(long stepSeconds) {
        MirrorKit.snapshot(hue, "run1", online());
        keys.observe(ServiceName.HUE);
        clock.advance(Duration.ofSeconds(30));

        step(stepSeconds);

        clock.advance(GRACE.minusSeconds(30).minus(NANO));
        assertThat(keys.pending(ServiceName.HUE)).as("1 ns before the grace ends").isEqualTo(1);
        assertThat(keys.unresolved(ServiceName.HUE)).isZero();
        clock.advance(NANO);
        assertThat(keys.pending(ServiceName.HUE)).as("exactly at the end of the grace").isZero();
        assertThat(keys.unresolved(ServiceName.HUE)).isEqualTo(1);
    }

    /**
     * Regression pin: it passes on the wall-clock code too, because the start is read from the stepped clock there.
     * It holds the ticker version to the same answer.
     */
    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aStepBeforeTheHomeIsObservedDoesNotMoveItsStartRegressionPin(long stepSeconds) {
        MirrorKit.snapshot(hue, "run1", online());
        step(stepSeconds);
        keys.observe(ServiceName.HUE);

        clock.advance(GRACE.minus(NANO));
        assertThat(keys.unresolved(ServiceName.HUE)).isZero();
        clock.advance(NANO);
        assertThat(keys.unresolved(ServiceName.HUE)).isEqualTo(1);
    }

    /**
     * Regression pin: it passes on the wall-clock code too, because the restart is stamped from the stepped clock
     * there. It holds the ticker version to the same answer.
     */
    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aNewEpochRestartsTheGraceFromTheStepRegressionPin(long stepSeconds) {
        MirrorKit.snapshot(hue, "run1", online());
        keys.observe(ServiceName.HUE);
        clock.advance(GRACE);
        assertThat(keys.unresolved(ServiceName.HUE)).isEqualTo(1);
        step(stepSeconds);

        MirrorKit.snapshot(hue, "run2", online());
        keys.observe(ServiceName.HUE);
        assertThat(keys.unresolved(ServiceName.HUE)).as("discovering again").isZero();
        assertThat(keys.pending(ServiceName.HUE)).isEqualTo(1);

        clock.advance(GRACE.minus(NANO));
        assertThat(keys.unresolved(ServiceName.HUE)).isZero();
        clock.advance(NANO);
        assertThat(keys.unresolved(ServiceName.HUE)).isEqualTo(1);
    }

    @Test
    void oneReadJudgesTheGraceOnceSoAKeyIsNeverBothPendingAndUnresolved() {
        AtomicLong now = new AtomicLong(ticker.getAsLong());
        UnresolvedKeys ticking = new UnresolvedKeys(mirrors::get, service -> List.of("rooms/lounge"),
            now::getAndIncrement, GRACE);
        MirrorKit.snapshot(hue, "run1", online());
        ticking.observe(ServiceName.HUE);
        long start = now.get() - 1;
        now.set(start + GRACE.toNanos() - 1);

        UnresolvedKeys.Counts counts = ticking.read(ServiceName.HUE);

        assertThat(counts).as("the first reading is 1 ns before the end of the grace, the next is at it")
            .isEqualTo(new UnresolvedKeys.Counts(1, 0));
        assertThat(ticking.read(ServiceName.HUE)).as("and the one after is past it")
            .isEqualTo(new UnresolvedKeys.Counts(0, 1));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void eachServiceKeepsItsOwnStartAcrossAStep(long stepSeconds) {
        MirrorKit.snapshot(hue, "run1", online());
        keys.observe(ServiceName.HUE);
        clock.advance(Duration.ofSeconds(20));
        step(stepSeconds);
        MirrorKit.snapshot(sonos, "run1", Map.of("household/home", new SonosHomeView(true)));
        keys.observe(ServiceName.SONOS);

        clock.advance(Duration.ofSeconds(40));

        assertThat(keys.unresolved(ServiceName.HUE)).as("hue has been online for 60 s").isEqualTo(1);
        assertThat(keys.unresolved(ServiceName.SONOS)).as("sonos for 40 s").isZero();
        assertThat(keys.pending(ServiceName.SONOS)).isEqualTo(1);
    }
}
