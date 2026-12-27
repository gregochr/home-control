package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.gregochr.home.admin.client.MusicClients;
import org.gregochr.home.admin.client.ServiceClient;
import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.settings.AdminSettings;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Which client of the wired source has which deadline: the search's is longer, and a swap would cut it short. */
class AdminBeansTest {

    private static final Duration READS = Duration.ofSeconds(2);

    private static Duration deadline(Object client) {
        return (Duration) ReflectionTestUtils.getField((ServiceClient) client, "deadline");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSearchClientHasEightSecondsAndEveryOtherReadTwo() {
        AdminSettings settings = new AdminSettings(URI.create("http://127.0.0.1:1"),
            URI.create("http://127.0.0.1:2"), URI.create("http://127.0.0.1:3"), URI.create("http://127.0.0.1:4"),
            Duration.ZERO);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            ServiceSource source = new AdminBeans().serviceSource(settings, executor);

            MusicClients music = ((Optional<MusicClients>) ReflectionTestUtils.getField(source, "music"))
                .orElseThrow();
            assertThat(deadline(music.search())).isEqualTo(Duration.ofSeconds(8));
            assertThat(deadline(music.reads())).isEqualTo(READS);
            assertThat(deadline(ReflectionTestUtils.getField(source, "sonos"))).isEqualTo(READS);
            assertThat(deadline(ReflectionTestUtils.getField(source, "hue"))).isEqualTo(READS);
            assertThat(deadline(((Optional<?>) ReflectionTestUtils.getField(source, "deck")).orElseThrow()))
                .isEqualTo(READS);
        }
    }
}
