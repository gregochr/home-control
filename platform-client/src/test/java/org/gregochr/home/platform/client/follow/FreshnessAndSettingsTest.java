package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.Test;

/** Link states and the freshness window, and what the settings refuse. */
class FreshnessAndSettingsTest {

    private final ManualTicker ticker = new ManualTicker();
    private final Freshness freshness = new Freshness(Duration.ofSeconds(30), ticker);

    @Test
    void aStreamThatNeverConnectedIsOfflineWithNoActivity() {
        assertThat(freshness.link()).isEqualTo(LinkState.OFFLINE);
        assertThat(freshness.isFresh()).isFalse();
        assertThat(freshness.activityAge()).isNull();
        assertThat(freshness.connected()).isFalse();
    }

    @Test
    void aConnectionIsSyncingUntilItIsCaughtUpThenOk() {
        freshness.opened();
        assertThat(freshness.link()).isEqualTo(LinkState.SYNCING);
        assertThat(freshness.connected()).isTrue();

        freshness.caughtUp();

        assertThat(freshness.link()).isEqualTo(LinkState.OK);
        assertThat(freshness.isFresh()).isTrue();
    }

    @Test
    void theFreshWindowEndsAfterThirtySecondsNotAtThem() {
        freshness.opened();
        freshness.caughtUp();

        ticker.advance(Duration.ofSeconds(30));
        assertThat(freshness.link()).as("exactly 30 s is still fresh").isEqualTo(LinkState.OK);
        ticker.advance(Duration.ofMillis(1));
        assertThat(freshness.link()).isEqualTo(LinkState.STALE);
        ticker.advance(Duration.ofSeconds(1));
        assertThat(freshness.isFresh()).isFalse();
    }

    @Test
    void activityRenewsTheWindow() {
        freshness.opened();
        freshness.caughtUp();
        ticker.advance(Duration.ofSeconds(40));

        freshness.activity();
        ticker.advance(Duration.ofSeconds(20));

        assertThat(freshness.link()).isEqualTo(LinkState.OK);
        assertThat(freshness.activityAge()).isEqualTo(Duration.ofSeconds(20));
    }

    @Test
    void closingMakesItOfflineAndLateCallsChangeNothing() {
        freshness.opened();
        freshness.caughtUp();

        freshness.closed();
        ticker.advance(Duration.ofSeconds(5));
        freshness.activity();
        freshness.caughtUp();
        ticker.advance(Duration.ofSeconds(1));

        assertThat(freshness.link()).isEqualTo(LinkState.OFFLINE);
        assertThat(freshness.activityAge()).as("the last activity is remembered").isEqualTo(Duration.ofSeconds(6));
    }

    @Test
    void aNewConnectionIsNotCaughtUpEvenIfTheLastOneWas() {
        freshness.opened();
        freshness.caughtUp();
        freshness.closed();

        ticker.advance(Duration.ofSeconds(10));
        freshness.opened();

        assertThat(freshness.link()).isEqualTo(LinkState.SYNCING);
    }

    @Test
    void aReadingJudgesTheLinkAndTheAgeFromOneTickerReading() {
        freshness.opened();
        freshness.caughtUp();
        ticker.advance(Duration.ofSeconds(30));

        Freshness.Reading reading = freshness.read();

        assertThat(reading.link()).isEqualTo(LinkState.OK);
        assertThat(reading.activityAge()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void anActivityDuringAReadNeverMakesTheAgeNegative() {
        AtomicBoolean armed = new AtomicBoolean();
        AtomicBoolean inside = new AtomicBoolean();
        AtomicReference<Freshness> subject = new AtomicReference<>();
        LongSupplier racing = () -> {
            long before = ticker.getAsLong();
            if (armed.get() && !inside.getAndSet(true)) {
                ticker.advance(Duration.ofSeconds(5));
                subject.get().activity();
            }
            return before;
        };
        subject.set(new Freshness(Duration.ofSeconds(30), racing));
        subject.get().opened();
        subject.get().caughtUp();
        armed.set(true);

        Freshness.Reading reading = subject.get().read();

        assertThat(inside).as("the activity did run during the read").isTrue();
        assertThat(reading.activityAge()).isGreaterThanOrEqualTo(Duration.ZERO);
    }

    @Test
    void aReadingOfAStreamThatWasNeverHeardHasNoAge() {
        assertThat(freshness.read()).isEqualTo(new Freshness.Reading(LinkState.OFFLINE, null));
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
    }

    @Test
    void everyDurationAndSizeMustBePositive() {
        Duration ok = Duration.ofSeconds(1);
        assertThatThrownBy(() -> new StreamSettings(Duration.ZERO, ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, 1))
            .hasMessageContaining("connectTimeout");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, Duration.ofSeconds(-1),
            1)).hasMessageContaining("livenessLimit");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, ok, 0))
            .hasMessageContaining("maxEventBytes");
        assertThatThrownBy(() -> new StreamSettings(ok, Duration.ZERO, ok, ok, ok, ok, ok, ok, ok, ok, ok, 1))
            .hasMessageContaining("headersTimeout");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, Duration.ZERO, ok, ok, ok, ok, ok, ok, ok, ok, 1))
            .hasMessageContaining("joinTimeout");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, Duration.ZERO, ok, ok, ok, ok, ok, ok, ok, 1))
            .hasMessageContaining("idleTimeout");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, Duration.ZERO, ok, ok, ok, ok, ok, ok, 1))
            .hasMessageContaining("idleCheckPeriod");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, Duration.ZERO, ok, ok, ok, ok, ok, 1))
            .hasMessageContaining("freshWindow");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, Duration.ZERO, ok, ok, ok, ok, 1))
            .hasMessageContaining("backoffInitial");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, Duration.ZERO, ok, ok, ok, 1))
            .hasMessageContaining("backoffMax");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, Duration.ZERO, ok, ok, 1))
            .hasMessageContaining("backoffResetAfter");
        assertThatThrownBy(() -> new StreamSettings(ok, ok, ok, ok, ok, ok, ok, ok, ok, Duration.ZERO, ok, 1))
            .hasMessageContaining("progressSlice");
    }

    @Test
    void anotherReadingChangesNothingElseAndCannotBeNone() {
        StreamSettings defaults = StreamSettings.defaults();

        StreamSettings headers = defaults.withReading(EventReading.HEADER_ONLY);

        assertThat(defaults.reading()).isEqualTo(EventReading.CHECKED);
        assertThat(headers.reading()).isEqualTo(EventReading.HEADER_ONLY);
        assertThat(headers.withReading(EventReading.CHECKED)).isEqualTo(defaults);
        assertThatThrownBy(() -> defaults.withReading(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theLinkWordsAreFixed() {
        assertThat(LinkState.OFFLINE.wire()).isEqualTo("offline");
        assertThat(LinkState.SYNCING.wire()).isEqualTo("syncing");
        assertThat(LinkState.OK.wire()).isEqualTo("ok");
        assertThat(LinkState.STALE.wire()).isEqualTo("stale");
    }
}
