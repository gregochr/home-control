package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** A pacer that keeps no note of its choices need not implement the hand-back of one. */
class RampPacerDefaultsTest {

    @Test
    void theDefaultHandBackDoesNothing() {
        RampPacer pacer = new RampPacer() {
            @Override
            public Optional<Long> nextCall(RampView ramp, long nowTick) {
                return Optional.empty();
            }

            @Override
            public List<RampView> choose(Collection<RampView> due, long nowTick) {
                return List.of();
            }
        };

        assertThatCode(() -> pacer.declined(Mockito.mock(RampView.class))).doesNotThrowAnyException();
    }
}
