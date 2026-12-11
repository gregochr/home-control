package org.gregochr.home.sonos.testing;

import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Makes every test server in this module listen on IPv4 loopback only, as a default that any explicit
 * {@code server.address} overrides.
 *
 * <p>On macOS a wildcard bind can be given a port that another test JVM's loopback listener holds, and that listener
 * then takes the test's requests and never answers (found by the H6e.2 loops). A test that starts a real server
 * proves the setting reached it with {@code LoopbackBinding}. It is set from code, not from a properties file,
 * because {@code SonosFixtureScanTest} deliberately bans a loopback address under {@code src/test/resources}.
 * Registered in {@code META-INF/spring.factories}.
 */
public final class LoopbackServerAddress implements EnvironmentPostProcessor {

    private static final String SOURCE_NAME = "loopbackServerAddress";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources()
            .addLast(new MapPropertySource(SOURCE_NAME, Map.of("server.address", "127.0.0.1")));
    }
}
