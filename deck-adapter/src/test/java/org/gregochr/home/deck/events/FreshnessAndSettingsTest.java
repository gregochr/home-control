package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

/** Link states and the freshness window, and what the settings refuse. */
class FreshnessAndSettingsTest {

    private static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");
    private final Freshness freshness = new Freshness(Duration.ofSeconds(30));

    @Test
    void aStreamThatNeverConnectedIsOfflineWithNoActivity() {
        assertThat(freshness.link(T0)).isEqualTo(LinkState.OFFLINE);
        assertThat(freshness.isFresh(T0)).isFalse();
        assertThat(freshness.activityAge(T0)).isNull();
        assertThat(freshness.connected()).isFalse();
    }

    @Test
    void aConnectionIsSyncingUntilItIsCaughtUpThenOk() {
        freshness.opened(T0);
        assertThat(freshness.link(T0)).isEqualTo(LinkState.SYNCING);
        assertThat(freshness.connected()).isTrue();

        freshness.caughtUp();

        assertThat(freshness.link(T0)).isEqualTo(LinkState.OK);
        assertThat(freshness.isFresh(T0)).isTrue();
    }

    @Test
    void theFreshWindowEndsAfterThirtySecondsNotAtThem() {
        freshness.opened(T0);
        freshness.caughtUp();

        assertThat(freshness.link(T0.plusSeconds(30))).as("exactly 30 s is still fresh").isEqualTo(LinkState.OK);
        assertThat(freshness.link(T0.plusSeconds(30).plusMillis(1))).isEqualTo(LinkState.STALE);
        assertThat(freshness.isFresh(T0.plusSeconds(31))).isFalse();
    }

    @Test
    void activityRenewsTheWindow() {
        freshness.opened(T0);
        freshness.caughtUp();

        freshness.activity(T0.plusSeconds(40));

        assertThat(freshness.link(T0.plusSeconds(60))).isEqualTo(LinkState.OK);
        assertThat(freshness.activityAge(T0.plusSeconds(60))).isEqualTo(Duration.ofSeconds(20));
    }

    @Test
    void closingMakesItOfflineAndLateCallsChangeNothing() {
        freshness.opened(T0);
        freshness.caughtUp();

        freshness.closed();
        freshness.activity(T0.plusSeconds(5));
        freshness.caughtUp();

        assertThat(freshness.link(T0.plusSeconds(6))).isEqualTo(LinkState.OFFLINE);
        assertThat(freshness.activityAge(T0.plusSeconds(6))).as("the last activity is remembered")
            .isEqualTo(Duration.ofSeconds(6));
    }

    @Test
    void aNewConnectionIsNotCaughtUpEvenIfTheLastOneWas() {
        freshness.opened(T0);
        freshness.caughtUp();
        freshness.closed();

        freshness.opened(T0.plusSeconds(10));

        assertThat(freshness.link(T0.plusSeconds(10))).isEqualTo(LinkState.SYNCING);
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        StreamSettings defaults = StreamSettings.defaults();

        assertThat(defaults.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(defaults.headersTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(defaults.joinTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(defaults.idleTimeout()).isEqualTo(Duration.ofSeconds(45));
        assertThat(defaults.freshWindow()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.backoffInitial()).isEqualTo(Duration.ofSeconds(1));
        assertThat(defaults.backoffMax()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.backoffResetAfter()).isEqualTo(Duration.ofSeconds(60));
        assertThat(defaults.livenessLimit()).isEqualTo(Duration.ofSeconds(120));
        assertThat(defaults.maxEventBytes()).isEqualTo(1_048_576L);
        assertThat(defaults.maxResources()).isEqualTo(1_000);
    }

    @Test
    void everyDurationAndSizeMustBePositive() {
        Duration ok = Duration.ofSeconds(1);
        assertThatThrownBy(() -> new StreamSettings(Duration.ZERO, ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, 1, 1))
            .hasMessageContaining("connectTimeout");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, Duration.ofSeconds(-1),
            1, 1)).hasMessageContaining("livenessLimit");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, 0, 1))
            .hasMessageContaining("maxEventBytes");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, 1, 0))
            .hasMessageContaining("maxResources");
        assertThatThrownBy(() -> new StreamSettings(ok, Duration.ZERO, ok, ok, ok, ok, ok, ok, ok, ok, ok, 1, 1))
            .hasMessageContaining("headersTimeout");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, Duration.ZERO, ok, ok, ok, ok, ok, ok, ok, ok, 1, 1))
            .hasMessageContaining("joinTimeout");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, Duration.ZERO, ok, ok, ok, ok, ok, ok, ok, 1, 1))
            .hasMessageContaining("idleTimeout");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, Duration.ZERO, ok, ok, ok, ok, ok, ok, 1, 1))
            .hasMessageContaining("idleCheckPeriod");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, Duration.ZERO, ok, ok, ok, ok, ok, 1, 1))
            .hasMessageContaining("freshWindow");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, Duration.ZERO, ok, ok, ok, ok, 1, 1))
            .hasMessageContaining("backoffInitial");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, Duration.ZERO, ok, ok, ok, 1, 1))
            .hasMessageContaining("backoffMax");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, Duration.ZERO, ok, ok, 1, 1))
            .hasMessageContaining("backoffResetAfter");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, ok, Duration.ZERO, ok, 1, 1))
            .hasMessageContaining("progressSlice");
    }

    @Test
    void theLinkWordsAreTheOnesTheDeckUses() {
        assertThat(LinkState.OFFLINE.wire()).isEqualTo("offline");
        assertThat(LinkState.SYNCING.wire()).isEqualTo("syncing");
        assertThat(LinkState.OK.wire()).isEqualTo("ok");
        assertThat(LinkState.STALE.wire()).isEqualTo("stale");
        assertThat(ServiceName.HUE.wire()).isEqualTo("hue");
        assertThat(ServiceName.SONOS.wire()).isEqualTo("sonos");
    }
}
