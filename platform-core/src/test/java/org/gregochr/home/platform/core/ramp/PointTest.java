package org.gregochr.home.platform.core.ramp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PointTest {

    @Test
    void aPointAtTheStartOrLaterIsAccepted() {
        assertThat(new Point(0, 12.0, null).offsetMs()).isZero();
        assertThat(new Point(500, 12.0, 300).mirek()).isEqualTo(300);
    }

    @Test
    void aPointBeforeTheStartIsRejected() {
        assertThatThrownBy(() -> new Point(-1, 12.0, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
