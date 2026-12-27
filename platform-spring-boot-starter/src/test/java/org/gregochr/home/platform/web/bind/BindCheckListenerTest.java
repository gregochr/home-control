package org.gregochr.home.platform.web.bind;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.servlet.ApplicationServletEnvironment;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * The listener reads each setting it checks from the environment, however it got there. It is added by hand here; an
 * app names it in its {@code spring.factories}. No web server is started, so nothing is bound.
 */
@Tag("spring")
class BindCheckListenerTest {

    private static SpringApplicationBuilder asking() {
        return new SpringApplicationBuilder(PlainApplication.class).web(WebApplicationType.NONE)
            .listeners(new BindCheckListener());
    }

    private static void assertRefused(String fragment, String... args) {
        assertThatThrownBy(() -> asking().run(args).close()).isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith(fragment);
    }

    private static void assertStarts(String... args) {
        try (ConfigurableApplicationContext context = asking().run(args)) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    @Test
    void aLoopbackAddressStarts() {
        assertStarts("--server.address=127.0.0.1", "--server.port=8784");
    }

    @Test
    void theServerAddressIsChecked() {
        assertRefused("server.address must be a loopback", "--server.address=192.0.2.10");
    }

    @Test
    void theManagementAddressIsCheckedWhenThePortsDiffer() {
        assertRefused("management.server.address must be a loopback", "--server.address=127.0.0.1",
            "--server.port=8784", "--management.server.port=9000", "--management.server.address=192.0.2.10");
        assertStarts("--server.address=127.0.0.1", "--server.port=8784", "--management.server.port=9000",
            "--management.server.address=127.0.0.1");
        // The same port is one server, which only the server port that was read can show.
        assertStarts("--server.address=127.0.0.1", "--server.port=8784", "--management.server.port=8784");
    }

    @Test
    void theAccessLogIsChecked() {
        assertRefused("server.tomcat.accesslog.enabled must not be true", "--server.address=127.0.0.1",
            "--server.tomcat.accesslog.enabled=on");
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdk.httpclient.HttpClient.log", "jdk.internal.httpclient.debug"})
    void theJdkClientsLoggingPropertiesAreChecked(String property) {
        String before = System.getProperty(property);
        System.setProperty(property, "all");
        try {
            assertRefused("The system property " + property + " must not be set", "--server.address=127.0.0.1");
        } finally {
            if (before == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, before);
            }
        }
    }

    @Test
    void anEnvironmentVariableIsSeenAsItWouldBeFromTheShell() {
        ApplicationServletEnvironment environment = new ApplicationServletEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
            new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                Map.of("SERVER_ADDRESS", "192.0.2.10")));

        assertThatThrownBy(() -> asking().environment(environment).run().close())
            .hasMessageStartingWith("server.address must be a loopback");
    }
}
