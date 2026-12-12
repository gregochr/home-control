package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

class SecurityHeadersValuesTest {

    @Test
    void everyResponseGetsTheSameSixHeadersWithTheirValuesAndNoStore() {
        Map<String, String> headers = SecurityHeaders.headers();

        assertThat(headers).containsEntry("X-Frame-Options", "DENY").containsEntry("X-Content-Type-Options", "nosniff")
            .containsEntry("Referrer-Policy", "no-referrer").containsEntry("Cross-Origin-Opener-Policy", "same-origin")
            .containsEntry("Cross-Origin-Resource-Policy", "same-origin").containsEntry("Cache-Control", "no-store")
            .containsKey("Content-Security-Policy").hasSize(7);
    }
}
