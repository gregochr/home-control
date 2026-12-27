package org.gregochr.home.admin.config;

import java.net.URI;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jakarta.servlet.DispatcherType;

import com.samskivert.mustache.Mustache;
import org.gregochr.home.admin.api.ArtServlet;
import org.gregochr.home.admin.api.SecurityHeadersFilter;
import org.gregochr.home.admin.client.ArtRelay;
import org.gregochr.home.admin.client.HttpServiceSource;
import org.gregochr.home.admin.client.MusicClients;
import org.gregochr.home.admin.client.ServiceClient;
import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.settings.AdminSettings;
import org.gregochr.home.platform.web.bind.BoundAddressListener;
import org.gregochr.home.platform.core.time.Ticker;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** The app's beans: the checked settings, the service clients, the Mustache compiler and the headers filter. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminProperties.class)
class AdminBeans {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration READ_DEADLINE = Duration.ofSeconds(2);

    /**
     * How long a search may take: music-service lets it wait 2 s for its turn and then gives Apple 5 s, and this must
     * outlast both so that the page shows music-service's own answer and not a timeout.
     */
    static final Duration SEARCH_DEADLINE = Duration.ofSeconds(8);

    @Bean
    AdminSettings adminSettings(AdminProperties properties) {
        return properties.settings();
    }

    /** The threads the reads run on: one virtual thread each, so a slow service holds nothing else up. */
    @Bean(destroyMethod = "close")
    ExecutorService readExecutor() {
        return Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("admin-read-", 0).factory());
    }

    @Bean
    ServiceSource serviceSource(AdminSettings settings, ExecutorService readExecutor) {
        ServiceClient sonos = client("sonos", settings.sonosUrl(), readExecutor);
        ServiceClient hue = client("hue", settings.hueUrl(), readExecutor);
        Optional<ServiceClient> deck = settings.deck().map(url -> client("deck", url, readExecutor));
        Optional<MusicClients> music = settings.music().map(url -> new MusicClients(
            client("music", url, readExecutor), client("music", url, readExecutor, SEARCH_DEADLINE)));
        return new HttpServiceSource(sonos, hue, deck, music, readExecutor);
    }

    /** What fetches art from sonos-service for the browser: one HTTP client, four slots, a deadline of its own. */
    @Bean
    ArtRelay artRelay(AdminSettings settings, ExecutorService readExecutor) {
        return new ArtRelay(settings.sonosUrl(), ServiceClient.httpClient(readExecutor, CONNECT_TIMEOUT),
            ArtRelay.DEADLINE, ArtRelay.SLOT_WAIT, Ticker.system());
    }

    /**
     * Serves {@code /art/*} outside Spring MVC, so that Spring never logs an art URL (see {@link ArtServlet}). The
     * registration is the only thing that maps the path.
     */
    @Bean
    ServletRegistrationBean<ArtServlet> artServlet(ArtRelay relay) {
        ServletRegistrationBean<ArtServlet> registration = new ServletRegistrationBean<>(new ArtServlet(relay::relay),
            "/art/*");
        registration.setName("artServlet");
        return registration;
    }

    /**
     * The compiler for the pages, in place of Boot's: HTML-escaping on, a missing variable or section is an error,
     * and no collector for the Spring environment, so a template can never read a property.
     */
    @Bean
    Mustache.Compiler mustacheCompiler(Mustache.TemplateLoader loader) {
        return Mustache.compiler().escapeHTML(true).strictSections(true).withLoader(loader);
    }

    /** Puts the security headers on every response, the error dispatch included, before anything else runs. */
    @Bean
    FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilter() {
        FilterRegistrationBean<SecurityHeadersFilter> registration = new FilterRegistrationBean<>(
            new SecurityHeadersFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setDispatcherTypes(EnumSet.allOf(DispatcherType.class));
        return registration;
    }

    @Bean
    BoundAddressListener boundAddressListener() {
        return new BoundAddressListener();
    }

    private static ServiceClient client(String name, URI base, ExecutorService executor) {
        return client(name, base, executor, READ_DEADLINE);
    }

    private static ServiceClient client(String name, URI base, ExecutorService executor, Duration deadline) {
        return new ServiceClient(name, base, ServiceClient.httpClient(executor, CONNECT_TIMEOUT), deadline);
    }
}
