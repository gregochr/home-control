package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;

/** The hard-failure rules, one by one, on a recording listener. */
class BridgeHealthTest {

    private final RecordingListener listener = new RecordingListener();
    private final BridgeHealth health = new BridgeHealth(listener);
    private final AtomicInteger reconnects = new AtomicInteger();

    private BridgeHealthTest online() {
        health.onForcedReconnect(reconnects::incrementAndGet);
        BridgeKit.caughtUp(health);
        return this;
    }

    private static BridgeResult<JsonNode> ok() {
        return new Ok<>(null);
    }

    private static BridgeResult<JsonNode> unreachable(Reason reason) {
        return new Unreachable<>(reason);
    }

    private static BridgeResult<JsonNode> timeout(Stage stage, boolean own) {
        return new TimedOut<>(stage, own);
    }

    @Test
    void theBridgeStartsOfflineAndSaysNothingUntilSomethingChanges() {
        health.record(ok());

        assertThat(listener.log()).isEmpty();
    }

    @Test
    void aDeclinedCallSaysNothingAboutTheBridge() {
        online();
        health.record(new BridgeResult.Declined<>());
        health.record(new BridgeResult.Declined<>());

        assertThat(listener.log()).containsExactly("online:true");
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aCatchUpIsTheOnlyWayOnline() {
        online();

        assertThat(listener.log()).containsExactly("online:true");
    }

    @Test
    void aSecondCatchUpSaysNothingNew() {
        online();

        BridgeKit.caughtUp(health);

        assertThat(listener.log()).containsExactly("online:true");
    }

    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"CONNECT_REFUSED", "NO_ROUTE"})
    void aRefusedConnectionAndNoRouteAreHardFailuresAtOnce(Reason reason) {
        online();

        health.record(unreachable(reason));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aTlsFailureIsAHardFailureAndReportsTlsFailed() {
        online();

        health.record(unreachable(Reason.TLS));

        assertThat(listener.log()).containsExactly("online:true", "tls:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aSingleResetIsNotAHardFailure() {
        online();

        health.record(unreachable(Reason.RESET));

        assertThat(listener.log()).containsExactly("online:true");
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aSecondResetInARowIsAHardFailure() {
        online();

        health.record(unreachable(Reason.RESET));
        health.record(unreachable(Reason.RESET));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void anAnsweredCallBetweenTwoResetsBreaksTheStreak() {
        online();

        health.record(unreachable(Reason.RESET));
        health.record(ok());
        health.record(unreachable(Reason.RESET));

        assertThat(listener.log()).containsExactly("online:true");
    }

    @Test
    void aBootingAnswerBreaksTheStreaksWhileTheBridgeIsOffline() {
        health.onForcedReconnect(reconnects::incrementAndGet);
        health.record(unreachable(Reason.TLS));
        health.record(ok());
        assertThat(listener.log()).containsExactly("tls:true", "tls:false");

        health.record(unreachable(Reason.TLS));
        health.record(unreachable(Reason.BOOTING));

        assertThat(listener.log()).as("a 503 means the handshake worked, so the TLS failure is over")
            .containsExactly("tls:true", "tls:false", "tls:true", "tls:false");
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void a503WhileTheStreamIsBelievedLiveTakesTheBridgeOfflineAndForcesAReconnect() {
        online();

        health.record(unreachable(Reason.BOOTING));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void a503RecordedInTheGenerationItBeganInStillTakesTheBridgeOfflineAndForcesAReconnect() {
        online();
        long since = health.mark();

        health.record(unreachable(Reason.BOOTING), since);

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void a503RecordedAfterAReplacementStreamHasCaughtUpIsIgnored() {
        online();
        long since = health.mark();
        BridgeKit.caughtUp(health);

        health.record(unreachable(Reason.BOOTING), since);

        assertThat(listener.log()).as("the recovered bridge stays online").containsExactly("online:true");
        assertThat(reconnects).as("the healthy stream is left alone").hasValue(0);
    }

    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"CONNECT_REFUSED", "NO_ROUTE", "TLS"})
    void aLateHardFailureRecordedAfterACatchUpIsIgnoredToo(Reason reason) {
        online();
        long since = health.mark();
        BridgeKit.caughtUp(health);

        health.record(unreachable(reason), since);

        assertThat(listener.log()).containsExactly("online:true");
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void lateResetsAndTimeoutsAfterACatchUpDoNotCountTowardsAHardFailure() {
        online();
        long since = health.mark();
        BridgeKit.caughtUp(health);

        health.record(unreachable(Reason.RESET), since);
        health.record(unreachable(Reason.RESET), since);
        health.record(timeout(Stage.REQUEST, true), since);
        health.record(timeout(Stage.REQUEST, true), since);
        health.record(unreachable(Reason.RESET));

        assertThat(listener.log()).as("only one current reset has happened").containsExactly("online:true");
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void anAnswerThatArrivesLateIsStillRecorded() {
        online();
        long since = health.mark();
        BridgeKit.caughtUp(health);

        health.record(new BridgeErrors<>(401, List.of()), since);

        assertThat(listener.log()).containsExactly("online:true", "key:true");
    }

    @Test
    void a503WhileAlreadyOfflineForcesNothingSoTheRetriesKeepTheirBackoff() {
        online();
        health.record(unreachable(Reason.BOOTING));

        health.record(unreachable(Reason.BOOTING));
        health.record(unreachable(Reason.BOOTING));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void a503BeforeTheFirstCatchUpForcesNothing() {
        health.onForcedReconnect(reconnects::incrementAndGet);

        health.record(unreachable(Reason.BOOTING));

        assertThat(listener.log()).isEmpty();
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void a503ThatFollowsACatchUpAgainForcesAReconnectAgain() {
        online();
        health.record(unreachable(Reason.BOOTING));
        BridgeKit.caughtUp(health);

        health.record(unreachable(Reason.BOOTING));

        assertThat(listener.log()).containsExactly("online:true", "online:false", "online:true", "online:false");
        assertThat(reconnects).hasValue(2);
    }

    @Test
    void aForcedReconnectRunsTheHookAndIsDroppedOnceClosed() {
        online();

        health.forceReconnect();
        assertThat(reconnects).hasValue(1);

        health.close();
        health.forceReconnect();
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void oneTimeoutIsNotAHardFailure() {
        online();

        health.record(timeout(Stage.REQUEST, true));

        assertThat(listener.log()).containsExactly("online:true");
        assertThat(reconnects).as("no reconnect is forced").hasValue(0);
    }

    @Test
    void twoTimeoutsThatRanTheirOwnFullDeadlineInARowAreAHardFailure() {
        online();

        health.record(timeout(Stage.REQUEST, true));
        health.record(timeout(Stage.REQUEST, true));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aCallCutShortByACommandDeadlineNeverCounts() {
        online();

        health.record(timeout(Stage.REQUEST, false));
        health.record(timeout(Stage.REQUEST, false));
        health.record(timeout(Stage.REQUEST, false));

        assertThat(listener.log()).containsExactly("online:true");
        assertThat(reconnects).as("no reconnect is forced").hasValue(0);
    }

    @Test
    void aLimiterDeadlineFailureNeverCountsWhateverItsFlag() {
        online();

        health.record(timeout(Stage.LIMITER, true));
        health.record(timeout(Stage.LIMITER, false));
        health.record(timeout(Stage.LIMITER, true));

        assertThat(listener.log()).containsExactly("online:true");
        assertThat(reconnects).as("no reconnect is forced").hasValue(0);
    }

    @Test
    void timeoutsThatDoNotCountDoNotBreakTheStreakEither() {
        online();

        health.record(timeout(Stage.REQUEST, true));
        health.record(timeout(Stage.LIMITER, false));
        health.record(timeout(Stage.REQUEST, false));
        health.record(timeout(Stage.REQUEST, true));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
    }

    @Test
    void anAnsweredCallBetweenTwoTimeoutsBreaksTheStreak() {
        online();

        health.record(timeout(Stage.REQUEST, true));
        health.record(ok());
        health.record(timeout(Stage.REQUEST, true));

        assertThat(listener.log()).containsExactly("online:true");
    }

    @Test
    void aRateLimitedAnswerBreaksTheStreaksAndIsNotAFailure() {
        online();

        health.record(timeout(Stage.REQUEST, true));
        health.record(new RateLimited<>());
        health.record(timeout(Stage.REQUEST, true));

        assertThat(listener.log()).containsExactly("online:true");
    }

    @Test
    void aBridgeErrorWithAStatusBreaksTheStreaksAndIsNotAFailure() {
        online();

        health.record(timeout(Stage.REQUEST, true));
        health.record(new BridgeErrors<>(404, List.of()));
        health.record(timeout(Stage.REQUEST, true));

        assertThat(listener.log()).containsExactly("online:true");
    }

    @Test
    void anErrorWithNoStatusSaysNothingAboutTheBridgeAndLeavesTheStreaks() {
        online();

        health.record(timeout(Stage.REQUEST, true));
        health.record(new BridgeErrors<>(0, List.of("The connection closed after the bridge began to answer")));
        health.record(timeout(Stage.REQUEST, true));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
    }

    @Test
    void theStreaksStartAgainAfterAHardFailure() {
        online();
        health.record(unreachable(Reason.CONNECT_REFUSED));

        health.record(timeout(Stage.REQUEST, true));
        health.record(unreachable(Reason.RESET));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aHardFailureWhileAlreadyOfflineIsNotReportedAgainAndDoesNotForceAReconnect() {
        online();
        health.record(unreachable(Reason.CONNECT_REFUSED));

        health.record(unreachable(Reason.CONNECT_REFUSED));
        health.record(unreachable(Reason.NO_ROUTE));

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aHardFailureBeforeTheFirstCatchUpDoesNotForceAReconnect() {
        health.onForcedReconnect(reconnects::incrementAndGet);

        health.record(unreachable(Reason.CONNECT_REFUSED));

        assertThat(listener.log()).isEmpty();
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void theBridgeComesBackOnlyFromTheNextCatchUp() {
        online();
        health.record(unreachable(Reason.CONNECT_REFUSED));

        health.record(ok());
        health.record(ok());
        assertThat(listener.log()).containsExactly("online:true", "online:false");

        BridgeKit.caughtUp(health);
        assertThat(listener.log()).containsExactly("online:true", "online:false", "online:true");
    }

    @Test
    void aSuccessfulHandshakeClearsTlsFailedWithoutBringingTheBridgeOnline() {
        online();
        health.record(unreachable(Reason.TLS));

        health.record(ok());

        assertThat(listener.log()).containsExactly("online:true", "tls:true", "online:false", "tls:false");
    }

    @Test
    void aSecondTlsFailureIsReportedOnce() {
        online();
        health.record(unreachable(Reason.TLS));

        health.record(unreachable(Reason.TLS));

        assertThat(listener.log()).containsExactly("online:true", "tls:true", "online:false");
    }

    @Test
    void aCatchUpClearsTlsFailed() {
        online();
        health.record(unreachable(Reason.TLS));

        BridgeKit.caughtUp(health);

        assertThat(listener.log()).containsExactly("online:true", "tls:true", "online:false", "tls:false",
            "online:true");
    }

    @Test
    void anIdentityMismatchReportsTlsFailedAndGoesOfflineAndForcesAReconnectIfItWasOnline() {
        online();

        health.identityMismatch();

        assertThat(listener.log()).containsExactly("online:true", "tls:true", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void anIdentityMismatchBeforeTheFirstCatchUpDoesNotForceAReconnect() {
        health.onForcedReconnect(reconnects::incrementAndGet);

        health.identityMismatch();

        assertThat(listener.log()).containsExactly("tls:true");
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aSuccessfulHandshakeDoesNotClearAnIdentityMismatchButAFullReadDoes() {
        health.identityMismatch();

        health.record(ok());
        assertThat(listener.log()).containsExactly("tls:true");

        BridgeKit.caughtUp(health);
        assertThat(listener.log()).containsExactly("tls:true", "tls:false", "online:true");
    }

    @Test
    void aTlsFailureAndAnIdentityMismatchTogetherNeedBothToClear() {
        health.record(unreachable(Reason.TLS));
        health.identityMismatch();

        health.record(ok());

        assertThat(listener.log()).containsExactly("tls:true");
    }

    @Test
    void cacheChangesArePassedToTheListener() {
        health.cacheChanged(CacheView::empty);

        assertThat(listener.log()).containsExactly("cache");
        assertThat(listener.lastView()).isSameAs(CacheView.empty());
    }

    @Test
    void theReconnectHookAndTheListenerCannotBeNull() {
        assertThatThrownBy(() -> new BridgeHealth(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> health.onForcedReconnect(null)).isInstanceOf(NullPointerException.class);
    }
}
