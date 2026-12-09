package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/** Status to result, the result's words, the status words and the settings' checks. */
class PushResultsTest {

    @Test
    void aTwoHundredAndAnyOther2xxIsTaken() {
        assertThat(PushResults.of(200)).isEqualTo(new PushResult.Ok(200));
        assertThat(PushResults.of(204)).isEqualTo(new PushResult.Ok(204));
        assertThat(PushResults.of(299)).isEqualTo(new PushResult.Ok(299));
    }

    @Test
    void aFourOhFourIsMissing() {
        assertThat(PushResults.of(404)).isEqualTo(new PushResult.Missing());
    }

    @Test
    void everyOtherClientErrorIsRejected() {
        assertThat(PushResults.of(400)).isEqualTo(new PushResult.Rejected(400));
        assertThat(PushResults.of(403)).isEqualTo(new PushResult.Rejected(403));
        assertThat(PushResults.of(405)).isEqualTo(new PushResult.Rejected(405));
        assertThat(PushResults.of(499)).isEqualTo(new PushResult.Rejected(499));
    }

    @Test
    void aServerErrorOrAnythingUnexpectedMeansCompanionIsDown() {
        assertThat(PushResults.of(500)).isEqualTo(new PushResult.Down("status-500"));
        assertThat(PushResults.of(503)).isEqualTo(new PushResult.Down("status-503"));
        assertThat(PushResults.of(302)).isEqualTo(new PushResult.Down("status-302"));
        assertThat(PushResults.of(199)).isEqualTo(new PushResult.Down("status-199"));
        assertThat(PushResults.of(300)).isEqualTo(new PushResult.Down("status-300"));
    }

    @Test
    void theResultsDescribeThemselvesForTheDebugLine() {
        assertThat(new PushResult.Ok(200).describe()).isEqualTo("200");
        assertThat(new PushResult.Missing().describe()).isEqualTo("404");
        assertThat(new PushResult.Rejected(422).describe()).isEqualTo("422");
        assertThat(new PushResult.Down("reset").describe()).isEqualTo("down:reset");
        assertThat(new PushResult.Interrupted().describe()).isEqualTo("interrupted");
    }

    @Test
    void aDownResultNeedsAKind() {
        assertThatThrownBy(() -> new PushResult.Down(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theStatusWordsAreTheDocumentedOnes() {
        assertThat(PushStatus.values()).extracting(PushStatus::wire).containsExactly("ok", "pending", "missing",
            "parked", "unpushed");
    }

    @Test
    void theDefaultSettingsAreStep5bs() {
        PusherSettings settings = PusherSettings.defaults(Duration.ofSeconds(60));

        assertThat(settings.spacing()).isEqualTo(Duration.ofMillis(50));
        assertThat(settings.pushDeadline()).isEqualTo(Duration.ofSeconds(2));
        assertThat(settings.backoffInitial()).isEqualTo(Duration.ofSeconds(1));
        assertThat(settings.backoffMax()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.resyncPeriod()).isEqualTo(Duration.ofSeconds(60));
        assertThat(settings.shutdownBudget()).isEqualTo(Duration.ofSeconds(2));
        assertThat(settings.shutdownGrace()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void everySettingMustBePositive() {
        Duration one = Duration.ofSeconds(1);

        assertThatThrownBy(() -> new PusherSettings(Duration.ZERO, one, one, one, one, one, one))
            .hasMessageContaining("spacing");
        assertThatThrownBy(() -> new PusherSettings(one, Duration.ZERO, one, one, one, one, one))
            .hasMessageContaining("pushDeadline");
        assertThatThrownBy(() -> new PusherSettings(one, one, Duration.ZERO, one, one, one, one))
            .hasMessageContaining("backoffInitial");
        assertThatThrownBy(() -> new PusherSettings(one, one, one, Duration.ZERO, one, one, one))
            .hasMessageContaining("backoffMax");
        assertThatThrownBy(() -> new PusherSettings(one, one, one, one, Duration.ofSeconds(-1), one, one))
            .hasMessageContaining("resyncPeriod");
        assertThatThrownBy(() -> new PusherSettings(one, one, one, one, one, Duration.ZERO, one))
            .hasMessageContaining("shutdownBudget");
        assertThatThrownBy(() -> new PusherSettings(one, one, one, one, one, one, Duration.ZERO))
            .hasMessageContaining("shutdownGrace");
    }
}
