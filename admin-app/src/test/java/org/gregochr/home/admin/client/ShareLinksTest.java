package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ShareLinksTest {

    @Test
    void anAppleLinkToAnItemIsOne() {
        assertThat(ShareLinks.isItemLink(
            "https://music.apple.com/gb/playlist/dinner/pl.0123456789abcdef0123456789abcdef")).isTrue();
        assertThat(ShareLinks.isItemLink("https://music.apple.com/gb/album/name/1234567890")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"words", "https://example.com/gb/album/name/1234567890",
        "https://music.apple.com/gb/album/name/nonsense", "http://music.apple.com/gb/album/name/1234567890"})
    void anythingElseIsNot(String text) {
        assertThat(ShareLinks.isItemLink(text)).isFalse();
    }
}
