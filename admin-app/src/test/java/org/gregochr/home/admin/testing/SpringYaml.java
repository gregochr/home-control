package org.gregochr.home.admin.testing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.ResolvableType;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;

/**
 * Reads YAML the way the services read {@code config.yaml}: with Spring Boot's own YAML loader (YAML 1.1, so
 * {@code on}, {@code yes} and {@code null} are not text when unquoted, and a duplicate key is an error) and its
 * {@link Binder}. A test that proves the Discovery page's YAML parses to what the page says uses this, never a bare
 * SnakeYAML load.
 */
public final class SpringYaml {

    private static final ResolvableType STRINGS = ResolvableType.forClassWithGenerics(Map.class, String.class,
        String.class);
    private static final ResolvableType KINDS = ResolvableType.forClassWithGenerics(Map.class,
        ResolvableType.forClass(String.class), STRINGS);

    private SpringYaml() {
    }

    /**
     * Loads and binds a name of a YAML text.
     *
     * @param yaml the text of a {@code config.yaml}
     * @return a binder over it
     * @throws IllegalStateException if Spring's loader refuses the text (a duplicate key, for one)
     */
    public static Binder binder(String yaml) {
        try {
            List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("config.yaml",
                new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)));
            return new Binder(ConfigurationPropertySources.from(sources));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Binds a {@code pins:} section, as a service's properties do.
     *
     * @param yaml the text of a {@code config.yaml}
     * @param name the property name of the section, such as {@code sonos.pins}
     * @return kind to (key to id), empty if there is nothing under the name
     */
    public static Map<String, Map<String, String>> pins(String yaml, String name) {
        return binder(yaml).bind(name, Bindable.<Map<String, Map<String, String>>>of(KINDS)).orElse(Map.of());
    }

    /**
     * Binds a map of text to text, such as one line of a pin.
     *
     * @param yaml the text of a {@code config.yaml}
     * @param name the property name of the map
     * @return key to value, empty if there is nothing under the name
     */
    public static Map<String, String> strings(String yaml, String name) {
        return binder(yaml).bind(name, Bindable.<Map<String, String>>of(STRINGS)).orElse(Map.of());
    }

    /**
     * Binds a text property.
     *
     * @param yaml the text of a {@code config.yaml}
     * @param name the property name, such as {@code sonos.household}
     * @return its value, or null if there is none
     */
    public static String text(String yaml, String name) {
        return binder(yaml).bind(name, Bindable.of(String.class)).orElse(null);
    }
}
