package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

import org.gregochr.home.deck.companion.CompanionApi;
import org.gregochr.home.deck.companion.PushResult;
import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.testing.FakeCompanionServer;
import org.gregochr.home.deck.testing.Layouts;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** How the configured Companion URL becomes the request path, through the bean that builds the call. */
@Tag("spring")
class CompanionUrlTest {

    @Test
    void aCompanionUrlWithATrailingSlashStillMakesOneSlashBeforeThePath() throws IOException {
        try (FakeCompanionServer server = new FakeCompanionServer();
            DeadlineRequestFactory factory = new DeadlineRequestFactory(Clock.systemUTC(), System::nanoTime,
                Duration.ofSeconds(2), Duration.ofSeconds(10))) {
            DeckLayout layout = Layouts.withCompanion(server.base() + "/");
            CompanionApi api = new CompanionBeans().companionApi(factory, layout);

            PushResult result = api.set("hue_link", "ok", Deadline.after(System::nanoTime, Duration.ofSeconds(10)));

            assertThat(result).isEqualTo(new PushResult.Ok(200));
            assertThat(server.requests().getFirst().path()).isEqualTo("/api/custom-variable/hue_link/value");
        }
    }

    @Test
    void aCompanionUrlWithNoTrailingSlashMakesTheSamePath() throws IOException {
        try (FakeCompanionServer server = new FakeCompanionServer();
            DeadlineRequestFactory factory = new DeadlineRequestFactory(Clock.systemUTC(), System::nanoTime,
                Duration.ofSeconds(2), Duration.ofSeconds(10))) {
            CompanionApi api = new CompanionBeans().companionApi(factory, Layouts.withCompanion(
                server.base().toString()));

            api.set("hue_link", "ok", Deadline.after(System::nanoTime, Duration.ofSeconds(10)));

            assertThat(server.requests().getFirst().path()).isEqualTo("/api/custom-variable/hue_link/value");
        }
    }
}
