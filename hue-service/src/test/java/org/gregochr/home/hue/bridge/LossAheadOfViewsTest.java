package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ObjectNode;

/**
 * A loss is never queued work: it is a flag, told ahead of the next view to be told, and every view that holds what
 * was changed after a loss is told after it (ADR-0045).
 */
class LossAheadOfViewsTest {

    private static final double CORRECTED = 1.5;

    private final BridgeCache cache = new BridgeCache(ClientRig.BRIDGE_ID);
    private final List<String> told = new ArrayList<>();
    private boolean lost;
    private boolean everLost;
    /** For each view told with the corrected value: whether it was told as known, and whether a loss preceded it. */
    private final List<Boolean> correctedToldKnown = new ArrayList<>();
    private boolean knownBeforeAnyLoss;
    private boolean offlineToldAsHeard;
    private Runnable whileTelling = () -> { };
    private final BridgeHealth health = new BridgeHealth(new BridgeStatusListener() {
        @Override
        public void online(boolean online) {
            told.add("online:" + online);
            offlineToldAsHeard |= !online && !lost;
        }

        @Override
        public void tlsFailed(boolean failed) {
        }

        @Override
        public void keyRejected(boolean rejected) {
        }

        @Override
        public void streamLost() {
            told.add("lost");
            lost = true;
            everLost = true;
        }

        @Override
        public void caughtUp(CacheView view) {
            told.add("heard");
            lost = false;
            cacheChanged(view);
        }

        @Override
        public void cacheChanged(CacheView view) {
            told.add("view");
            if (brightness(view, 0) == CORRECTED) {
                correctedToldKnown.add(!lost);
                knownBeforeAnyLoss |= !lost && !everLost;
            }
            Runnable once = whileTelling;
            whileTelling = () -> { };
            once.run();
        }
    });

    @BeforeEach
    void caughtUp() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        assertThat(BridgeKit.caughtUp(health, cache::current, health.connection())).isTrue();
        told.clear();
    }

    private static double brightness(CacheView view, int light) {
        return view.lights().get(light).dimming().brightness();
    }

    private void change(int light, double brightness) {
        ObjectNode update = BridgeJson.mapper().createObjectNode();
        update.put("id", cache.current().lights().get(light).id()).put("type", "light");
        update.putObject("dimming").put("brightness", brightness);
        cache.apply(List.of(new CacheEvent(CacheEvent.Kind.UPDATE, update)));
    }

    /** Does these while a view is being told, so that all they queue waits behind it. */
    private void whileAViewIsTold(Runnable steps) {
        whileTelling = steps;
        health.cacheChanged(cache::current);
    }

    @Test
    void aViewTakenFromTheQueueThatHasNotReadTheCacheYetIsToldAfterTheLoss() {
        health.cacheChanged(() -> {
            health.streamLost();
            change(0, CORRECTED);
            return cache.current();
        });

        assertThat(correctedToldKnown).containsExactly(false);
        assertThat(told).containsExactly("lost", "view");
    }

    @Test
    void aCatchUpQueuedBeforeALossDoesNotUndoIt() {
        whileAViewIsTold(() -> {
            assertThat(BridgeKit.caughtUp(health, cache::current, health.connection())).isTrue();
            health.streamLost();
        });

        assertThat(told).containsExactly("view", "lost", "view");
        assertThat(lost).isTrue();
    }

    @Test
    void aSourceLostTwiceIsHeardAgainAtOneCatchUp() {
        health.streamLost();
        health.streamLost();
        assertThat(BridgeKit.caughtUp(health, cache::current, health.connection())).isTrue();

        assertThat(lost).isFalse();
        assertThat(told).endsWith("heard", "view");
    }

    @Test
    void aLossIsToldThoughNothingElseIsQueued() {
        whileAViewIsTold(health::streamLost);

        assertThat(told).containsExactly("view", "lost");
    }

    /**
     * Every order of a batch, a loss, the merge it covers, a catch-up and going offline, while nothing is being told
     * and while a view is.
     */
    static Stream<Arguments> orders() {
        return Stream.of(false, true).flatMap(underWay -> permutations("BLMHO")
            .filter(order -> order.indexOf('L') < order.indexOf('M'))
            .map(order -> Arguments.of(underWay, order)));
    }

    private static Stream<String> permutations(String steps) {
        if (steps.isEmpty()) {
            return Stream.of("");
        }
        return IntStream.range(0, steps.length()).boxed().flatMap(at -> permutations(steps.substring(0, at)
            + steps.substring(at + 1)).map(rest -> steps.charAt(at) + rest));
    }

    private void step(char step) {
        switch (step) {
            case 'B' -> {
                change(1, 2.5);
                health.cacheChanged(cache::current);
            }
            case 'L' -> health.streamLost();
            case 'M' -> {
                change(0, CORRECTED);
                health.cacheChanged(cache::current);
            }
            case 'H' -> assertThat(BridgeKit.caughtUp(health, cache::current, health.connection())).isTrue();
            default -> health.record(new Unreachable<>(Reason.CONNECT_REFUSED));
        }
    }

    @ParameterizedTest
    @MethodSource("orders")
    void noCorrectedValueIsToldAsKnownBeforeTheCatchUpThatFollowsItsLoss(boolean underWay, String order) {
        Runnable steps = () -> order.chars().forEach(each -> step((char) each));
        if (underWay) {
            whileAViewIsTold(steps);
        } else {
            steps.run();
        }

        int heard = order.indexOf('H');
        assertThat(correctedToldKnown).isNotEmpty();
        if (heard < order.indexOf('L')) {
            assertThat(correctedToldKnown).containsOnly(false);
        }
        assertThat(knownBeforeAnyLoss).isFalse();
        assertThat(offlineToldAsHeard).as("the loss is told ahead of offline").isFalse();
        assertThat(lost).isEqualTo(order.indexOf('L') > heard || order.indexOf('O') > heard);
    }
}
