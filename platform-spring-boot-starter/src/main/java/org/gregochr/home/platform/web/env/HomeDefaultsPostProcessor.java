package org.gregochr.home.platform.web.env;

import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Gives every service the platform's defaults, as a property source of the lowest precedence, so a service can
 * still override each value in its own configuration.
 */
public final class HomeDefaultsPostProcessor implements EnvironmentPostProcessor {

    /** The name of the property source the defaults are added as. */
    public static final String SOURCE_NAME = "homePlatformDefaults";

    /** The defaults and why each one is set. */
    static final Map<String, Object> DEFAULTS = Map.of(
        // Request threads are virtual: a Prefer: wait or an event stream costs no platform thread.
        "spring.threads.virtual.enabled", "true",
        // The whole stop (queues 8 s + 2 s, streams 1 s) fits inside compose's 20 s grace period.
        "spring.lifecycle.timeout-per-shutdown-phase", "5s",
        // No static files: an unknown path becomes a problem-JSON 404, never a resource lookup.
        "spring.web.resources.add-mappings", "false",
        "server.tomcat.connection-timeout", "10s",
        // JSON logs, with the MDC keys (client, remote) as fields.
        "logging.structured.format.console", "ecs",
        // Liveness and readiness probes are needed outside Kubernetes too (the Docker HEALTHCHECK uses them).
        "management.endpoint.health.probes.enabled", "true",
        // Multipart is never used, and Tomcat would parse it from its own stream, past the body limit's counter.
        "spring.servlet.multipart.enabled", "false",
        // Tomcat's own cap on a urlencoded form body, matching the 16 KB body limit.
        "server.tomcat.max-http-form-post-size", "16KB");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, DEFAULTS));
    }
}
