package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.gregochr.home.platform.core.media.ImageType;
import org.junit.jupiter.api.Test;

/** The headers of an art answer: the page's own policy and cache rule are replaced, and nothing else is passed on. */
class ArtHeadersTest {

    @Test
    void anImageThatMayBeKeptIsPrivateForADayAndImmutable() {
        Map<String, String> headers = ArtHeaders
            .of(new ArtRelay.Answer.Image(ImageType.JPEG, new byte[] {1, 2, 3}, true));

        assertThat(headers).containsExactly(Map.entry("Content-Type", "image/jpeg"),
            Map.entry("Content-Length", "3"),
            Map.entry("Cache-Control", "private, max-age=86400, immutable"),
            Map.entry("Content-Security-Policy", "default-src 'none'; sandbox"),
            Map.entry("X-Content-Type-Options", "nosniff"),
            Map.entry("Cross-Origin-Resource-Policy", "same-origin"));
    }

    @Test
    void anImageThatMayNotBeKeptIsNotStoredAndIsServedUnderItsSniffedType() {
        Map<String, String> headers = ArtHeaders.of(new ArtRelay.Answer.Image(ImageType.PNG, new byte[10], false));

        assertThat(headers).containsEntry("Content-Type", "image/png").containsEntry("Content-Length", "10")
            .containsEntry("Cache-Control", "no-store");
    }

    @Test
    void nothingToShowIsNotStoredAndHasNoTypeOrLength() {
        Map<String, String> headers = ArtHeaders.of(new ArtRelay.Answer.NotFound());

        assertThat(headers).containsExactly(Map.entry("Cache-Control", "no-store"),
            Map.entry("Content-Security-Policy", "default-src 'none'; sandbox"),
            Map.entry("X-Content-Type-Options", "nosniff"),
            Map.entry("Cross-Origin-Resource-Policy", "same-origin"));
    }
}
