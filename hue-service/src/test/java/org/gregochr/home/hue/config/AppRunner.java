package org.gregochr.home.hue.config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.mockito.Mockito;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Starts the whole service in a test, outside a test context, with properties of the test's choosing. */
final class AppRunner {

    private AppRunner() {
    }

    /** A monitor that does nothing, so that a context can start with no bridge at all. */
    @TestConfiguration(proxyBeanMethods = false)
    static class QuietMonitor {

        @Bean
        @Primary
        BridgeMonitor quietMonitor() {
            return Mockito.mock(BridgeMonitor.class);
        }
    }

    /** A builder for the service with the stub executor and a quiet monitor, on a random port. */
    static SpringApplicationBuilder builder(Path keyFile, String... extra) {
        return builder(QuietMonitor.class, keyFile, extra);
    }

    /** A builder whose monitor comes from the given test configuration instead of {@link QuietMonitor}. */
    static SpringApplicationBuilder builder(Class<?> monitor, Path keyFile, String... extra) {
        List<String> properties = new ArrayList<>(List.of("hue.server-port=0", "hue.bridge-ip=127.0.0.1",
            "hue.bridge-id=0000000000000000", "hue.app-key-file=" + keyFile));
        properties.addAll(List.of(extra));
        return new SpringApplicationBuilder(HueServiceApplication.class, StubBeans.class, monitor)
            .profiles("test").web(WebApplicationType.SERVLET).properties(properties.toArray(String[]::new));
    }
}
