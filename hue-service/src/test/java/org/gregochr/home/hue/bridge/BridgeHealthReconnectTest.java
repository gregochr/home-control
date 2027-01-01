package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;

/** A call that began before the service's own forced reconnect says nothing about the bridge. */
class BridgeHealthReconnectTest {

    private final RecordingListener listener = new RecordingListener();
    private final BridgeHealth health = new BridgeHealth(listener);
    private final AtomicInteger reconnects = new AtomicInteger();

    private void online() {
        health.onForcedReconnect(reconnects::incrementAndGet);
        BridgeKit.caughtUp(health);
    }

    private static BridgeResult<JsonNode> unreachable(Reason reason) {
        return new Unreachable<>(reason);
    }

    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"CONNECT_REFUSED", "NO_ROUTE", "TLS"})
    void aHardFailureFromACallThatBeganBeforeTheServicesOwnForcedReconnectIsIgnored(Reason reason) {
        online();
        long since = health.mark();
        health.forceReconnect();

        health.record(unreachable(reason), since);

        assertThat(listener.log()).as("the service tore its own connection down, not the bridge")
            .containsExactly("online:true");
        assertThat(reconnects).as("only the forced reconnect itself").hasValue(1);
    }

    /** Guard: a call that began after the forced reconnect describes the bridge as it is. */
    @Test
    void aHardFailureFromACallThatBeganAfterAForcedReconnectStillTakesTheBridgeOffline() {
        online();
        health.forceReconnect();
        long since = health.mark();

        health.record(unreachable(Reason.CONNECT_REFUSED), since);

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(2);
    }

    @Test
    void aResetFromBeforeAForcedReconnectDoesNotCountTowardsAHardFailure() {
        online();
        long stale = health.mark();
        health.forceReconnect();
        long fresh = health.mark();

        health.record(unreachable(Reason.RESET), stale);
        health.record(unreachable(Reason.RESET), fresh);

        assertThat(listener.log()).as("one current reset is not enough").containsExactly("online:true");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aHardFailureThatForcesAReconnectAlsoMakesCallsAlreadyInFlightStale() {
        online();
        long inFlight = health.mark();
        health.record(unreachable(Reason.CONNECT_REFUSED));
        List<String> afterTheForcedFailure = List.copyOf(listener.log());

        health.record(unreachable(Reason.TLS), inFlight);

        assertThat(listener.log()).as("a TLS failure from before the forced reconnect reports nothing")
            .isEqualTo(afterTheForcedFailure);
    }

    @Test
    void aStaleHardFailureAfterAForcedReconnectStillLeavesAnAnswerRecorded() {
        online();
        long since = health.mark();
        health.forceReconnect();

        health.record(new BridgeErrors<>(401, List.of()), since);

        assertThat(listener.log()).containsExactly("online:true", "key:true");
    }

    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"CONNECT_REFUSED", "NO_ROUTE", "TLS"})
    void aHardFailureFromACallThatBeganDuringTheTeardownIsIgnoredOnceTheTeardownHasEnded(Reason reason) {
        AtomicLong duringTeardown = new AtomicLong();
        health.onForcedReconnect(() -> duringTeardown.set(health.mark()));
        BridgeKit.caughtUp(health);
        health.forceReconnect();
        health.teardownEnded();

        health.record(unreachable(reason), duringTeardown.get());

        assertThat(listener.log()).as("the call began while the service was closing its own connection")
            .containsExactly("online:true");
    }

    /** Guard: a call that begins after the teardown has ended is judged as normal. */
    @Test
    void aHardFailureFromACallThatBeganAfterTheTeardownEndedStillTakesTheBridgeOffline() {
        online();
        health.forceReconnect();
        health.teardownEnded();

        health.record(unreachable(Reason.CONNECT_REFUSED), health.mark());

        assertThat(listener.log()).containsExactly("online:true", "online:false");
    }

    @Test
    void aBridgeGoingOfflineGivesUpItsStreamBeforeItIsReportedOffline() {
        List<String> heard = new ArrayList<>();
        BridgeHealth ordered = new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
                heard.add("online:" + online);
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void cacheChanged(CacheView view) {
            }

            @Override
            public void streamLost() {
                heard.add("stream lost");
            }
        });
        ordered.onForcedReconnect(reconnects::incrementAndGet);
        BridgeKit.caughtUp(ordered);
        heard.clear();

        ordered.record(unreachable(Reason.CONNECT_REFUSED));

        assertThat(heard).containsExactly("stream lost", "online:false");
        assertThat(reconnects).hasValue(1);
    }

    /** Where the stale-stream timer of the stream before goes, around the catching up. */
    private enum Stale { BEFORE, WHILE_THE_READ_IS_TOLD, AFTER }

    @ParameterizedTest
    @EnumSource(Stale.class)
    void aStaleTimerAroundCatchingUpNeverLeavesAHealthyStreamUnheard(Stale when) {
        List<String> heard = new ArrayList<>();
        AtomicLong generation = new AtomicLong();
        AtomicReference<Runnable> whileTold = new AtomicReference<>(() -> { });
        AtomicReference<BridgeHealth> racing = new AtomicReference<>();
        racing.set(new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
                heard.add("online:" + online);
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void cacheChanged(CacheView view) {
                whileTold.getAndSet(() -> { }).run();
            }

            @Override
            public void streamLost() {
                heard.add("lost");
            }

            @Override
            public void caughtUp(CacheView view) {
                heard.add("heard");
                cacheChanged(view);
            }
        }));
        BridgeHealth bridge = racing.get();
        BridgeKit.caughtUp(bridge, CacheView::empty, bridge.connection());
        bridge.streamLost();
        long connection = bridge.connection();
        generation.set(bridge.generation());
        Runnable stale = () -> bridge.streamStale(generation.get());
        switch (when) {
            case BEFORE -> {
                stale.run();
                BridgeKit.caughtUp(bridge, CacheView::empty, connection);
            }
            case WHILE_THE_READ_IS_TOLD -> {
                whileTold.set(stale);
                BridgeKit.caughtUp(bridge, CacheView::empty, connection);
            }
            case AFTER -> {
                BridgeKit.caughtUp(bridge, CacheView::empty, connection);
                stale.run();
            }
        }
        assertThat(heard.stream().filter(entry -> !entry.startsWith("online")).reduce((first, last) -> last))
            .contains("heard");
        assertThat(heard.stream().filter(entry -> entry.startsWith("online")).reduce((first, last) -> last))
            .contains("online:true");
    }

    /** What can take the bridge offline under a stream that has caught up. */
    private enum Offline { CONNECT_REFUSED, BOOTING, TWO_RESETS, ANOTHER_BRIDGE }

    @ParameterizedTest
    @EnumSource(Offline.class)
    void whateverTakesTheBridgeOfflineUnderACaughtUpStreamEndsThatStream(Offline cause) {
        online();
        long connection = health.connection();

        switch (cause) {
            case CONNECT_REFUSED -> health.record(unreachable(Reason.CONNECT_REFUSED));
            case BOOTING -> health.record(unreachable(Reason.BOOTING));
            case TWO_RESETS -> {
                health.record(unreachable(Reason.RESET));
                health.record(unreachable(Reason.RESET));
            }
            case ANOTHER_BRIDGE -> health.identityMismatch();
        }

        assertThat(listener.log()).contains("online:false");
        assertThat(reconnects).hasValue(1);
        assertThat(health.connection()).isNotEqualTo(connection);
    }

    /** What ends the connection a read was made on. */
    private enum Ending { HARD_FAILURE, FORCED }

    @ParameterizedTest
    @EnumSource(Ending.class)
    void aReadOnAConnectionThatHasSinceBeenEndedRestoresNothing(Ending how) {
        online();
        long connection = health.connection();
        if (how == Ending.HARD_FAILURE) {
            health.record(unreachable(Reason.CONNECT_REFUSED));
        } else {
            health.forceReconnect();
        }
        List<String> told = List.copyOf(listener.log());
        List<String> stream = listener.stream();

        assertThat(BridgeKit.caughtUp(health, CacheView::empty, connection)).isFalse();

        assertThat(listener.stream()).isEqualTo(stream);
        assertThat(listener.log()).isEqualTo(told);
    }

    @Test
    void aReadRestoresThoughTheBridgeWasCalledOfflineWhileItRanIfNothingEndedItsConnection() {
        online();
        long connection = health.connection();
        health.streamStale(health.generation());

        assertThat(BridgeKit.caughtUp(health, CacheView::empty, connection)).isTrue();

        assertThat(listener.stream()).endsWith("heard");
        assertThat(listener.log()).containsSubsequence("online:false", "online:true");
    }
    /** What takes the bridge offline, ending the connection, before the reconciler forces a reconnect too. */
    @ParameterizedTest
    @EnumSource(value = Offline.class, names = {"CONNECT_REFUSED", "BOOTING"})
    void aConnectionEndedTwiceStaysEnded(Offline cause) {
        online();
        long connection = health.connection();
        health.record(unreachable(cause == Offline.BOOTING ? Reason.BOOTING : Reason.CONNECT_REFUSED));

        health.forceReconnect();

        assertThat(BridgeKit.caughtUp(health, CacheView::empty, connection)).isFalse();
    }

    @Test
    void aFailureFoundWithTheBridgeAlreadyOfflineDoesNotEndTheConnectionBeingMade() {
        long connection = health.connection();

        health.record(unreachable(Reason.CONNECT_REFUSED));

        assertThat(BridgeKit.caughtUp(health, CacheView::empty, connection)).isTrue();
    }
}
