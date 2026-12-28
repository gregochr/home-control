package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.Level;
import org.gregochr.home.deck.events.HueGroupView;
import org.gregochr.home.deck.events.HueHomeView;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.MirrorKit;
import org.gregochr.home.deck.events.MusicHomeView;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.events.SonosHomeView;
import org.gregochr.home.deck.events.View;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

/** Keys the deck relies on that a snapshot lacks: pending, then unresolved after a minute, warned once per epoch. */
class UnresolvedKeysTest {

    private final ManualClock clock = new ManualClock();
    private final Mirror hue = new Mirror(ServiceName.HUE, 100, service -> { });
    private final Mirror sonos = new Mirror(ServiceName.SONOS, 100, service -> { });
    private final Map<ServiceName, Mirror> mirrors = new EnumMap<>(Map.of(ServiceName.HUE, hue,
        ServiceName.SONOS, sonos, ServiceName.MUSIC, new Mirror(ServiceName.MUSIC, 100, service -> { })));
    private final UnresolvedKeys keys = new UnresolvedKeys(mirrors::get, UnresolvedKeysTest::configured,
        clock.ticker(), Duration.ofSeconds(60));

    private static List<String> configured(ServiceName service) {
        return switch (service) {
            case HUE -> List.of("rooms/lounge", "zones/bed1");
            case SONOS -> List.of("rooms/lounge");
            case MUSIC -> List.of();
        };
    }

    private static void snapshot(Mirror mirror, String epoch, Map<String, View> views) {
        MirrorKit.snapshot(mirror, epoch, views);
    }

    @Test
    void aMusicEntryTheListLacksIsCountedOnceItsLibraryHasBeenOnlineForTheGrace() {
        Mirror music = new Mirror(ServiceName.MUSIC, 100, service -> { });
        UnresolvedKeys entries = new UnresolvedKeys(service -> music, service -> List.of("entries/calm"),
            clock.ticker(), Duration.ofSeconds(60));
        snapshot(music, "run1", Map.of("library/home", new MusicHomeView(true, "ok")));
        entries.observe(ServiceName.MUSIC);

        clock.advance(Duration.ofSeconds(60));

        assertThat(entries.unresolved(ServiceName.MUSIC)).isEqualTo(1);
    }

    @Test
    void everythingMissingIsPendingBeforeAnySnapshot() {
        keys.evaluate();

        assertThat(keys.pending(ServiceName.HUE)).isEqualTo(2);
        assertThat(keys.unresolved(ServiceName.HUE)).isZero();
        assertThat(keys.pending(ServiceName.SONOS)).isEqualTo(1);
    }

    @Test
    void aKeyStaysPendingUntilTheHomeResourceHasBeenOnlineForSixtySeconds() {
        snapshot(hue, "run1", Map.of("bridge/home", new HueHomeView(true), "rooms/lounge", HueGroupView.UNKNOWN));
        keys.observe(ServiceName.HUE);

        clock.advance(Duration.ofSeconds(59));
        assertThat(keys.pending(ServiceName.HUE)).isEqualTo(1);
        assertThat(keys.unresolved(ServiceName.HUE)).isZero();

        clock.advance(Duration.ofSeconds(1));
        assertThat(keys.pending(ServiceName.HUE)).isZero();
        assertThat(keys.unresolved(ServiceName.HUE)).isEqualTo(1);
    }

    @Test
    void aHomeThatGoesOfflineStartsTheGraceOverAndOneThatStaysOnlineKeepsItsClock() {
        snapshot(hue, "run1", Map.of("bridge/home", new HueHomeView(true)));
        keys.observe(ServiceName.HUE);
        clock.advance(Duration.ofSeconds(30));
        keys.observe(ServiceName.HUE);
        clock.advance(Duration.ofSeconds(30));
        assertThat(keys.unresolved(ServiceName.HUE)).as("the clock was not restarted by a second observe")
            .isEqualTo(2);

        snapshot(hue, "run1", Map.of("bridge/home", new HueHomeView(false)));
        keys.observe(ServiceName.HUE);
        assertThat(keys.unresolved(ServiceName.HUE)).isZero();
        assertThat(keys.pending(ServiceName.HUE)).isEqualTo(2);

        snapshot(hue, "run1", Map.of("bridge/home", new HueHomeView(null)));
        keys.observe(ServiceName.HUE);
        assertThat(keys.pending(ServiceName.HUE)).isEqualTo(2);
    }

    @Test
    void aServiceThatRestartsGetsTheGraceAgainAndIsNotWarnedAboutAtOnce() {
        try (LogCapture log = new LogCapture()) {
            snapshot(hue, "run1", Map.of("bridge/home", new HueHomeView(true)));
            keys.observe(ServiceName.HUE);
            clock.advance(Duration.ofSeconds(60));
            keys.evaluate();
            assertThat(keys.unresolved(ServiceName.HUE)).isEqualTo(2);
            assertThat(warnings(log)).hasSize(1);

            snapshot(hue, "run2", Map.of("bridge/home", new HueHomeView(true)));
            keys.observe(ServiceName.HUE);
            keys.evaluate();
            assertThat(keys.unresolved(ServiceName.HUE)).as("discovering again").isZero();
            assertThat(keys.pending(ServiceName.HUE)).isEqualTo(2);
            assertThat(warnings(log)).as("no warning for the new run yet").hasSize(1);

            clock.advance(Duration.ofSeconds(59));
            keys.evaluate();
            assertThat(warnings(log)).hasSize(1);
            clock.advance(Duration.ofSeconds(1));
            keys.evaluate();
            assertThat(warnings(log)).as("the new run's grace is over").hasSize(2);
        }
    }

    @Test
    void aMirrorWithoutAnEpochIsNeverWarnedAbout() {
        try (LogCapture log = new LogCapture()) {
            snapshot(hue, null, Map.of("bridge/home", new HueHomeView(true)));
            keys.observe(ServiceName.HUE);
            clock.advance(Duration.ofSeconds(120));

            keys.evaluate();

            assertThat(warnings(log)).isEmpty();
        }
    }

    @Test
    void theSonosHomeResourceCountsToo() {
        snapshot(sonos, "run1", Map.of("household/home", new SonosHomeView(true)));
        keys.observe(ServiceName.SONOS);
        clock.advance(Duration.ofSeconds(60));

        assertThat(keys.unresolved(ServiceName.SONOS)).isEqualTo(1);
    }

    @Test
    void aResolvedKeyIsNeitherPendingNorUnresolved() {
        snapshot(sonos, "run1", Map.of("household/home", new SonosHomeView(true), "rooms/lounge",
            HueGroupView.UNKNOWN));
        keys.observe(ServiceName.SONOS);
        clock.advance(Duration.ofSeconds(60));

        assertThat(keys.unresolved(ServiceName.SONOS)).isZero();
        assertThat(keys.pending(ServiceName.SONOS)).isZero();
    }

    @Test
    void theWarningWaitsForTheGraceAndComesOncePerEpoch() {
        try (LogCapture log = new LogCapture()) {
            snapshot(hue, "run1", Map.of("bridge/home", new HueHomeView(true)));
            keys.observe(ServiceName.HUE);
            clock.advance(Duration.ofSeconds(59));
            keys.evaluate();
            assertThat(warnings(log)).isEmpty();

            clock.advance(Duration.ofSeconds(1));
            keys.evaluate();
            keys.evaluate();
            assertThat(warnings(log)).hasSize(1);
            assertThat(warnings(log).getFirst()).contains("rooms/lounge", "zones/bed1", "hue");

            snapshot(hue, "run2", Map.of("bridge/home", new HueHomeView(true)));
            keys.evaluate();
            keys.evaluate();
            assertThat(warnings(log)).as("a new epoch warns again").hasSize(2);
        }
    }

    @Test
    void noWarningWithoutAnEpochOrWhenNothingIsMissing() {
        try (LogCapture log = new LogCapture()) {
            keys.evaluate();
            snapshot(sonos, "run1", Map.of("household/home", new SonosHomeView(true), "rooms/lounge",
                HueGroupView.UNKNOWN));
            keys.observe(ServiceName.SONOS);
            clock.advance(Duration.ofSeconds(120));
            keys.evaluate();

            assertThat(warnings(log)).isEmpty();
        }
    }

    private static List<String> warnings(LogCapture log) {
        return log.events().stream().filter(event -> event.getLevel() == Level.WARN)
            .map(event -> event.getFormattedMessage()).toList();
    }
}
