package org.gregochr.home.admin.config;

import org.gregochr.home.admin.settings.BindCheck;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Checks, before the context exists, that the app is configured to listen on loopback only (see {@link BindCheck}).
 * It is registered in {@code META-INF/spring.factories} and runs after the configuration files are loaded, so it sees
 * an environment variable that overrides {@code server.address} as well as the file.
 */
public final class BindCheckListener
        implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        ConfigurableEnvironment environment = event.getEnvironment();
        BindCheck.checkConfigured(environment.getProperty("server.address"), environment.getProperty("server.port"),
            environment.getProperty("management.server.port"),
            environment.getProperty("management.server.address"));
        BindCheck.checkLogging(environment.getProperty("server.tomcat.accesslog.enabled", Boolean.class, false),
            System.getProperty("jdk.httpclient.HttpClient.log"), System.getProperty("jdk.internal.httpclient.debug"));
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
