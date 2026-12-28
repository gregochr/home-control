package org.gregochr.home.deck.publicfiles;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gregochr.home.deck.config.DeckProperties;
import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.VariableNames;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The files in {@code companion/} (STEP-6 6b): {@code variables.txt} is what the adapter would write for the example
 * configuration, and {@code home-control.companionconfig} is a placeholder Companion export that holds exactly the
 * two connections and those variables. A run with {@code -Dcompanion.write=true} rewrites {@code variables.txt}
 * (the template's variables are checked against it, so the template is edited by hand when the list changes).
 */
class CompanionFilesTest {

    private static final Path REPOSITORY = Path.of("..").toAbsolutePath().normalize();
    private static final Path EXAMPLE = REPOSITORY.resolve("config.example.yaml");
    private static final Path VARIABLES = REPOSITORY.resolve("companion").resolve("variables.txt");
    private static final Path TEMPLATE = REPOSITORY.resolve("companion").resolve("home-control.companionconfig");

    private static final Set<String> TOP_LEVEL_KEYS = Set.of("version", "type", "instances", "custom_variables");
    private static final int EXPORT_FORMAT_VERSION = 12;
    private static final Set<String> ALLOWED_URLS = Set.of("http://127.0.0.1:8781", "http://127.0.0.1:8782");
    /** An entry's variables, which must keep their value through a Companion restart (docs/STEP-12B.md 5). */
    private static final Pattern PERSISTED = Pattern.compile("music_[a-z0-9_]+_(name|item|play)");
    private static final Pattern URL = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://[^\\s\"\\\\]*");
    private static final Pattern IPV4 = Pattern.compile("(?<![0-9.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![0-9])");
    private static final Pattern IPV6 = Pattern.compile(
        "(?i)(?<![0-9a-z])[0-9a-f]{0,4}(?::[0-9a-f]{0,4}){2,7}(?![0-9a-z])");

    @Test
    void variablesTxtIsWhatTheExampleConfigurationProduces() throws IOException {
        String expected = expectedVariables(bindExampleLayout());

        if (Boolean.getBoolean("companion.write")) {
            Files.createDirectories(VARIABLES.getParent());
            Files.writeString(VARIABLES, expected, StandardCharsets.UTF_8);
        }

        assertThat(Files.readString(VARIABLES, StandardCharsets.UTF_8))
            .as("companion/variables.txt; regenerate with ./mvnw -pl deck-adapter -am test "
                + "-Dtest=CompanionFilesTest -Dcompanion.write=true -Dsurefire.failIfNoSpecifiedTests=false."
                + " Expected content:%n%s", expected)
            .isEqualTo(expected);
    }

    @Test
    void theTemplateHoldsExactlyTheConnectionsAndTheVariables() throws IOException {
        List<String> variables = Files.readAllLines(VARIABLES, StandardCharsets.UTF_8);
        String template = Files.readString(TEMPLATE, StandardCharsets.UTF_8);

        assertThat(variables).isNotEmpty();
        assertThat(problems(template, variables)).isEmpty();
    }

    @Test
    void aTemplateThatIsNotJsonIsRejected() {
        assertThat(problems("{ not json", List.of("a"))).singleElement().asString().contains("does not parse");
    }

    @Test
    void aTemplateWithAnExtraTopLevelKeyIsRejected() throws IOException {
        String extra = validTemplate().replace("\"type\": \"full\",", "\"type\": \"full\", \"pages\": {},");

        assertThat(problems(extra, List.of("sonos_online"))).singleElement().asString().contains("top-level keys");
    }

    @Test
    void aTemplateWithAMissingTopLevelKeyIsRejected() {
        assertThat(problems("{\"version\": 12, \"type\": \"full\", \"instances\": {}}", List.of("a")))
            .anySatisfy(problem -> assertThat(problem).contains("top-level keys"));
    }

    @Test
    void aTemplateOfAnotherVersionOrTypeIsRejected() throws IOException {
        String template = validTemplate().replace("\"version\": 12", "\"version\": 13")
            .replace("\"type\": \"full\"", "\"type\": \"page\"");

        assertThat(problems(template, List.of("sonos_online"))).hasSize(2);
    }

    @Test
    void aVariableThatIsMissingOrExtraIsRejected() throws IOException {
        assertThat(problems(validTemplate(), List.of("sonos_online", "hue_online"))).singleElement().asString()
            .contains("custom variables").contains("hue_online");
        assertThat(problems(validTemplate(), List.of())).singleElement().asString().contains("sonos_online");
    }

    @Test
    void aVariableWithAValueIsRejected() throws IOException {
        String template = validTemplate().replace("\"defaultValue\": \"\"", "\"defaultValue\": \"on\"");

        assertThat(problems(template, List.of("sonos_online"))).singleElement().asString().contains("default");
    }

    @Test
    void onlyAMusicEntrysVariablesKeepTheirValue() throws IOException {
        String persisted = validTemplate().replace("\"persistCurrentValue\": false", "\"persistCurrentValue\": true");
        String entry = validTemplate().replace("sonos_online", "music_calm_play");

        assertThat(problems(persisted, List.of("sonos_online"))).singleElement().asString().contains("persist");
        assertThat(problems(entry, List.of("music_calm_play"))).singleElement().asString().contains("persist");
        assertThat(problems(entry.replace("\"persistCurrentValue\": false", "\"persistCurrentValue\": true"),
            List.of("music_calm_play"))).isEmpty();
    }

    @Test
    void anUrlThatIsNotTheTwoPrefixesIsRejected() throws IOException {
        for (String url : List.of("http://127.0.0.1:8783", "http://127.0.0.1:8000", "http://127.0.0.1:8781/v1",
            "http://localhost:8781", "https://127.0.0.1:8781", "http://192.0.2.10:8782", "ftp://127.0.0.1:8781")) {
            String template = validTemplate().replace("http://127.0.0.1:8781", url);

            assertThat(problems(template, List.of("sonos_online")))
                .as(url).isNotEmpty().anySatisfy(problem -> assertThat(problem).contains("address"));
        }
    }

    @Test
    void anAddressOutsideAnUrlIsRejected() throws IOException {
        for (String address : List.of("192.0.2.10", "10.1.2.3", "fe80::1", "2001:db8::7", "localhost")) {
            String template = validTemplate().replace("\"description\": \"\"", "\"description\": \"at " + address
                + "\"");

            assertThat(problems(template, List.of("sonos_online")))
                .as(address).anySatisfy(problem -> assertThat(problem).contains("address"));
        }
    }

    @Test
    void theConnectionsMustBeTheTwoGenericHttpInstances() throws IOException {
        String renamed = validTemplate().replace("\"label\": \"hue\"", "\"label\": \"lights\"");
        String module = validTemplate().replace("\"moduleId\": \"generic-http\"", "\"moduleId\": \"other\"");
        String upgrade = validTemplate().replace("\"lastUpgradeIndex\": -1", "\"lastUpgradeIndex\": 3");

        assertThat(problems(renamed, List.of("sonos_online"))).singleElement().asString().contains("connections");
        assertThat(problems(module, List.of("sonos_online"))).isNotEmpty();
        assertThat(problems(upgrade, List.of("sonos_online"))).isNotEmpty();
    }

    @Test
    void theWholeProblemListIsEmptyForTheValidSample() throws IOException {
        assertThat(problems(validTemplate(), List.of("sonos_online"))).isEmpty();
    }

    private static String validTemplate() throws IOException {
        return """
            {
              "version": 12,
              "type": "full",
              "instances": {
                "http-sonos": {
                  "moduleId": "generic-http", "label": "sonos", "enabled": true, "lastUpgradeIndex": -1,
                  "config": {"prefix": "http://127.0.0.1:8781"}
                },
                "http-hue": {
                  "moduleId": "generic-http", "label": "hue", "enabled": true, "lastUpgradeIndex": -1,
                  "config": {"prefix": "http://127.0.0.1:8782"}
                }
              },
              "custom_variables": {
                "sonos_online": {"description": "", "defaultValue": "", "persistCurrentValue": false, "sortOrder": 0}
              }
            }
            """;
    }

    /**
     * Checks a template against the variable list.
     *
     * @param template the template's text
     * @param variables the names in {@code variables.txt}
     * @return what is wrong, empty if nothing
     */
    private static List<String> problems(String template, List<String> variables) {
        JsonNode root;
        try {
            root = JsonMapper.builder().build().readTree(template);
        } catch (RuntimeException e) {
            return List.of("the template does not parse: " + e.getClass().getSimpleName());
        }
        List<String> problems = new ArrayList<>();
        Set<String> keys = new TreeSet<>(root.propertyNames());
        if (!keys.equals(new TreeSet<>(TOP_LEVEL_KEYS))) {
            problems.add("the top-level keys must be exactly " + new TreeSet<>(TOP_LEVEL_KEYS) + " but are " + keys);
        }
        if (root.path("version").asInt() != EXPORT_FORMAT_VERSION) {
            problems.add("the version must be " + EXPORT_FORMAT_VERSION);
        }
        if (!"full".equals(root.path("type").asString())) {
            problems.add("the type must be full");
        }
        problems.addAll(connectionProblems(root.path("instances")));
        problems.addAll(variableProblems(root.path("custom_variables"), variables));
        problems.addAll(addressProblems(template));
        return problems;
    }

    private static List<String> connectionProblems(JsonNode instances) {
        List<String> problems = new ArrayList<>();
        List<String> found = new ArrayList<>();
        for (JsonNode instance : instances) {
            found.add(instance.path("label").asString() + " " + instance.path("config").path("prefix").asString());
            if (!"generic-http".equals(instance.path("moduleId").asString())
                || instance.path("lastUpgradeIndex").asInt(0) != -1 || !instance.path("enabled").asBoolean(false)) {
                problems.add("every connection must be an enabled generic-http with lastUpgradeIndex -1");
            }
        }
        found.sort(Comparator.naturalOrder());
        if (!found.equals(List.of("hue http://127.0.0.1:8782", "sonos http://127.0.0.1:8781"))) {
            problems.add("the connections must be sonos and hue on the two prefixes, but are " + found);
        }
        return problems;
    }

    private static List<String> variableProblems(JsonNode definitions, List<String> variables) {
        List<String> problems = new ArrayList<>();
        Set<String> names = new TreeSet<>(definitions.propertyNames());
        if (!names.equals(new TreeSet<>(variables))) {
            Set<String> missing = new TreeSet<>(variables);
            missing.removeAll(names);
            Set<String> extra = new TreeSet<>(names);
            extra.removeAll(variables);
            problems.add("the custom variables differ from variables.txt: missing " + missing + ", extra " + extra);
        }
        for (String name : names) {
            if (!"".equals(definitions.path(name).path("defaultValue").asString("x"))) {
                problems.add("the variable " + name + " must have an empty default");
            }
            if (definitions.path(name).path("persistCurrentValue").asBoolean() != PERSISTED.matcher(name).matches()) {
                problems.add("the variable " + name + " must persist its value only if it is a music entry's");
            }
        }
        return problems;
    }

    private static List<String> addressProblems(String template) {
        List<String> problems = new ArrayList<>();
        Matcher urls = URL.matcher(template);
        while (urls.find()) {
            if (!ALLOWED_URLS.contains(urls.group())) {
                problems.add("an address that is not one of the two prefixes: " + urls.group());
            }
        }
        Matcher ips = IPV4.matcher(template);
        while (ips.find()) {
            if (!"127.0.0.1".equals(ips.group())) {
                problems.add("an address that is not loopback: " + ips.group());
            }
        }
        Matcher ipv6 = IPV6.matcher(template);
        while (ipv6.find()) {
            problems.add("an IPv6 address: " + ipv6.group());
        }
        if (template.toLowerCase(Locale.ROOT).contains("localhost")) {
            problems.add("an address by name: localhost");
        }
        return problems;
    }

    private static String expectedVariables(DeckLayout layout) {
        return VariableNames.all(layout).stream().sorted().map(name -> name + "\n").reduce("", String::concat);
    }

    private static DeckLayout bindExampleLayout() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("example",
            new FileSystemResource(EXAMPLE));
        DeckProperties properties = new Binder(ConfigurationPropertySources.from(sources.getFirst())).bind("deck",
            Bindable.of(DeckProperties.class), new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).get();
        return properties.layout();
    }
}
