package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.admin.settings.AdminSettings;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

/**
 * The {@code admin} section of the repository's {@code config.example.yaml}, bound through the real
 * {@link AdminProperties} and checked by the real {@link AdminSettings} rules, so that an example the app would
 * refuse at start-up (a wrong property name, a URL that is not an address) fails the build.
 */
class ExampleConfigTest {

    private static final Path EXAMPLE = Path.of("..", "config.example.yaml");

    @Test
    void theExampleAdminSectionBindsAndPassesEveryRule() throws IOException {
        AdminProperties properties = bind();
        AdminSettings settings = properties.settings();

        assertThat(properties.serverPort()).isEqualTo(8784);
        assertThat(settings.sonosUrl()).isEqualTo(URI.create("http://127.0.0.1:8781"));
        assertThat(settings.hueUrl()).isEqualTo(URI.create("http://127.0.0.1:8782"));
        assertThat(settings.deck()).contains(URI.create("http://127.0.0.1:8783"));
        assertThat(settings.music()).contains(URI.create("http://127.0.0.1:8785"));
        assertThat(settings.refresh()).isEqualTo(Duration.ofSeconds(15));
    }

    @Test
    void theExampleSaysTheSameAsTheDefaults() throws IOException {
        AdminProperties example = bind();
        AdminProperties defaults = new Binder(new MapConfigurationPropertySource()).bindOrCreate("admin",
            AdminProperties.class);

        assertThat(example).isEqualTo(defaults);
    }

    private static AdminProperties bind() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("example",
            new FileSystemResource(EXAMPLE));
        // Strict: a key under admin that no property takes fails instead of being ignored.
        return new Binder(ConfigurationPropertySources.from(sources.getFirst())).bind("admin",
            Bindable.of(AdminProperties.class), new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).get();
    }
}
