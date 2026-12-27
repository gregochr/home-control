package org.gregochr.home.platform.web.bind;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The checks are opt-in: the starter on the classpath turns neither on, so a service that listens on the LAN starts as
 * it did.
 */
@Tag("spring")
class OptInTest {

    @Test
    void theStarterRegistersNoEnvironmentCheck() {
        assertThat(new SpringApplication(PlainApplication.class).getListeners()).isNotEmpty()
            .noneMatch(BindCheckListener.class::isInstance);
    }

    @Test
    void anAppThatDoesNotAskStartsWithSettingsTheCheckRefuses() {
        // No web server is started, so nothing is bound to the address.
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(PlainApplication.class)
                .web(WebApplicationType.NONE).run("--server.address=192.0.2.10", "--management.server.port=0",
                    "--server.tomcat.accesslog.enabled=true")) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    @Test
    void anAppThatDoesNotAskHasNoBoundAddressCheck() {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(PlainApplication.class)
                .web(WebApplicationType.SERVLET).run("--server.port=0")) {
            assertThat(context.getBeansOfType(BoundAddressListener.class)).isEmpty();
        }
    }
}
