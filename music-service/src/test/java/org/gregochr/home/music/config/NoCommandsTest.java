package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The executor and the projection refuse everything. */
class NoCommandsTest {

    private final NoCommands none = new NoCommands();

    @Test
    void everythingIsRefused() {
        assertThatThrownBy(() -> none.execute(null, null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> none.reported(null, null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> none.settledBy(null, null, null))
            .isInstanceOf(UnsupportedOperationException.class);
    }
}
