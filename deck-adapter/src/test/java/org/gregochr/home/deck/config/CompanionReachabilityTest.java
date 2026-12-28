package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanionServer;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.web.spi.DeviceStatusProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * What health says about Companion as the first answer is awaited, missed and then given: {@code unknown} until the
 * adapter has had an answer or a failure, {@code no} after a failure, {@code yes} once Companion answers.
 */
@Tag("spring")
class CompanionReachabilityTest {

    private static String reachable(ConfigurableApplicationContext context) {
        Object report = context.getBean(DeviceStatusProvider.class).devices().get("companion");
        return report instanceof Map<?, ?> companion ? String.valueOf(companion.get("reachable")) : "none";
    }

    @Test
    void reachableIsUnknownUntilTheFirstAnswerThenNoAfterAMissedOneThenYes() throws Exception {
        AtomicBoolean answering = new AtomicBoolean();
        try (FakeEventServer sonos = new FakeEventServer(); FakeEventServer hue = new FakeEventServer();
            FakeCompanionServer companion = new FakeCompanionServer()) {
            companion.script(request -> answering.get() ? FakeCompanionServer.status(200) : companion.hold());

            try (ConfigurableApplicationContext context = new SpringApplicationBuilder(DeckAdapterApplication.class)
                .profiles("test").web(WebApplicationType.SERVLET).run("--server.port=0",
                    "--deck.sonos-url=" + sonos.eventsUri().toString().replace("/v1/events", ""),
                    "--deck.hue-url=" + hue.eventsUri().toString().replace("/v1/events", ""),
                    "--deck.companion-url=" + companion.base())) {
                companion.awaitRequests(1);
                assertThat(reachable(context)).as("the first request is still waiting for an answer")
                    .isEqualTo("unknown");

                Eventually.await("the missed answer to show as no", () -> "no".equals(reachable(context)));
                answering.set(true);

                Eventually.await("the answer to show as yes", () -> "yes".equals(reachable(context)));
            }
        }
    }
}
