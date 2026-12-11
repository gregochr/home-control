package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

class SecurityHeadersForPathTest {

    @Test
    void everyPathGetsTheSameSixHeadersWithTheirValues() {
        Map<String, String> headers = SecurityHeaders.forPath("/");

        assertThat(headers).containsEntry("X-Frame-Options", "DENY").containsEntry("X-Content-Type-Options", "nosniff")
            .containsEntry("Referrer-Policy", "no-referrer").containsEntry("Cross-Origin-Opener-Policy", "same-origin")
            .containsEntry("Cross-Origin-Resource-Policy", "same-origin").containsKey("Content-Security-Policy")
            .hasSize(7);
    }

    @Test
    void everythingButStaticFilesIsNoStore() {
        assertThat(SecurityHeaders.forPath("/")).containsEntry("Cache-Control", "no-store");
        assertThat(SecurityHeaders.forPath("/staticx")).containsEntry("Cache-Control", "no-store");
        assertThat(SecurityHeaders.forPath(null)).containsEntry("Cache-Control", "no-store");
    }

    @Test
    void staticFilesSetTheirOwnCaching() {
        assertThat(SecurityHeaders.forPath("/static/admin.css")).doesNotContainKey("Cache-Control").hasSize(6);
        assertThat(SecurityHeaders.forPath("/static/")).doesNotContainKey("Cache-Control");
    }
}
