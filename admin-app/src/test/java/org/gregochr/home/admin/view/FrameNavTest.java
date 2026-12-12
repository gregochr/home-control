package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A link's path is written into an address by the template, so it holds nothing that could change the address. */
class FrameNavTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "discovery", "commands", "a-1", "0"})
    void aPathOfLowercaseLettersDigitsAndHyphensIsAccepted(String path) {
        assertThat(new Frame.Nav("Text", path, false).navPath()).isEqualTo(path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/discovery", "Discovery", "a b", "a/b", "a?b", "a&b", "a.b", "a_b", "../x", "javascript:x",
        "a\n", "é"})
    void anythingElseIsRefused(String path) {
        assertThatThrownBy(() -> new Frame.Nav("Text", path, false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aNullPartIsRefused() {
        assertThatThrownBy(() -> new Frame.Nav(null, "", false)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Frame.Nav("Text", null, false)).isInstanceOf(NullPointerException.class);
    }
}
