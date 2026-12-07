package org.gregochr.home.platform.core.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;

class CausesTest {

    @Test
    void aFailureAndItsCausesComeOutermostFirst() {
        IOException inner = new IOException("inner");
        IllegalStateException middle = new IllegalStateException("middle", inner);
        RuntimeException outer = new RuntimeException("outer", middle);

        assertThat(Causes.chain(outer)).containsExactly(outer, middle, inner);
    }

    @Test
    void aFailureWithNoCauseIsAChainOfOne() {
        IOException only = new IOException();

        assertThat(Causes.chain(only)).containsExactly(only);
    }

    @Test
    void nothingIsNoChain() {
        assertThat(Causes.chain(null)).isEmpty();
    }

    @Test
    void theChainStopsAtTheDepthLimit() {
        Throwable deepest = new IOException("deepest");
        Throwable top = deepest;
        for (int depth = 1; depth < Causes.MAX_DEPTH + 5; depth++) {
            top = new IllegalStateException("level " + depth, top);
        }

        assertThat(Causes.chain(top)).hasSize(Causes.MAX_DEPTH).doesNotContain(deepest);
    }

    @Test
    void aChainExactlyAtTheLimitIsWhole() {
        Throwable deepest = new IOException("deepest");
        Throwable top = deepest;
        for (int depth = 1; depth < Causes.MAX_DEPTH; depth++) {
            top = new IllegalStateException("level " + depth, top);
        }

        assertThat(Causes.chain(top)).hasSize(Causes.MAX_DEPTH).endsWith(deepest);
    }
}
