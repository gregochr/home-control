package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks that {@code docs/API.md} documents exactly the endpoints in this service's committed {@code openapi.json}:
 * the set of (method, path) in the {@code ## sonos-service} section's {@code ### METHOD /path} headings, with the
 * path template exactly as {@code openapi.json} spells it, must equal the set of (method, path) in the document's
 * {@code paths}. Both sets must be non-empty, and a failure lists the difference both ways.
 *
 * <p>Only endpoint headings are read. A {@code ###} heading that does not start with an HTTP method is ordinary
 * prose structure and is ignored; one that does start with a method but is not a well-formed
 * {@code ### METHOD /path} is an error, so a typo cannot hide an endpoint. Curl examples and the rest of the text are
 * not parsed, and this test does not prove that what the text says is true: that is for review.
 */
class ApiDocumentationTest {

    private static final Path API_DOC = Path.of("..", "docs", "API.md");
    private static final Path OPENAPI = Path.of("openapi.json");
    private static final String SECTION = "## sonos-service";
    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS",
        "TRACE");
    private static final Pattern ENDPOINT = Pattern.compile("^### ([A-Z]+) (/\\S*)\\s*$");

    @Test
    void theDocumentedEndpointsAreExactlyTheOpenApiEndpoints() throws IOException {
        Set<String> documented = documented(Files.readString(API_DOC, StandardCharsets.UTF_8), SECTION);
        Set<String> published = published(Files.readString(OPENAPI, StandardCharsets.UTF_8));

        assertThat(published).as("endpoints in sonos-service/openapi.json").isNotEmpty();
        assertThat(documented).as("endpoint headings in the '%s' section of docs/API.md", SECTION).isNotEmpty();
        assertThat(documented).withFailMessage("%s", difference(documented, published)).isEqualTo(published);
    }

    @Test
    void aHeadingRemovedFromTheDocumentIsReportedAsMissing() {
        Set<String> published = Set.of("GET /v1/state", "POST /v1/rooms/{room}/play");
        Set<String> documented = documented("## sonos-service\n\n### GET /v1/state\n", SECTION);

        assertThat(difference(documented, published))
            .contains("In openapi.json but missing from docs/API.md", "POST /v1/rooms/{room}/play")
            .doesNotContain("GET /v1/state");
    }

    @Test
    void aBogusHeadingAddedToTheDocumentIsReportedAsExtra() {
        Set<String> published = Set.of("GET /v1/state");
        Set<String> documented = documented("## sonos-service\n\n### GET /v1/state\n\n### POST /v1/bogus\n",
            SECTION);

        assertThat(difference(documented, published))
            .contains("In docs/API.md but not in openapi.json", "POST /v1/bogus");
    }

    @Test
    void matchingSetsHaveNoDifference() {
        Set<String> published = Set.of("GET /v1/state", "HEAD /v1/events");
        Set<String> documented = documented("## sonos-service\n### GET /v1/state\n### HEAD /v1/events\n", SECTION);

        assertThat(documented).isEqualTo(published);
        assertThat(difference(documented, published)).isEmpty();
    }

    @Test
    void onlyTheNamedSectionIsRead() {
        String markdown = """
            ## hue-service
            ### GET /v1/scenes/{scene}/recall
            ## sonos-service
            ### GET /v1/state
            #### POST /v1/not-an-endpoint-heading
            ### Rooms: reported state
            ## What clients must know
            ### GET /v1/after
            """;

        assertThat(documented(markdown, SECTION)).containsExactly("GET /v1/state");
    }

    @Test
    void aMalformedMethodHeadingIsAnError() {
        assertThatThrownBy(() -> documented("## sonos-service\n### GET v1/state\n", SECTION))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("### GET v1/state");
    }

    @Test
    void aRepeatedHeadingIsAnError() {
        assertThatThrownBy(() -> documented("## sonos-service\n### GET /v1/state\n### GET /v1/state\n", SECTION))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("GET /v1/state");
    }

    @Test
    void aMissingSectionIsAnError() {
        assertThatThrownBy(() -> documented("## other\n### GET /v1/state\n", SECTION))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining(SECTION);
    }

    @Test
    void onlyHttpMethodsInPathsCountAsEndpoints() {
        String json = """
            {"paths": {"/v1/events": {"get": {}, "head": {}, "summary": "ignored", "parameters": []},
                       "/v1/state": {"get": {}}}}
            """;

        assertThat(published(json)).containsExactlyInAnyOrder("GET /v1/events", "HEAD /v1/events", "GET /v1/state");
    }

    /** The (method, path) pairs of the endpoint headings in one section, as {@code "METHOD /path"}. */
    static Set<String> documented(String markdown, String section) {
        List<String> lines = markdown.lines().toList();
        int start = lines.indexOf(section);
        if (start < 0) {
            throw new IllegalStateException("No line is exactly '" + section + "'");
        }
        Set<String> found = new TreeSet<>();
        for (String line : lines.subList(start + 1, lines.size())) {
            if (line.startsWith("## ")) {
                break;
            }
            String endpoint = endpoint(line);
            if (endpoint != null && !found.add(endpoint)) {
                throw new IllegalStateException("The heading '" + line + "' appears twice in '" + section + "'");
            }
        }
        return found;
    }

    private static String endpoint(String line) {
        if (!line.startsWith("### ")) {
            return null;
        }
        String first = line.substring("### ".length()).split(" ", 2)[0];
        if (!METHODS.contains(first)) {
            return null;
        }
        Matcher matcher = ENDPOINT.matcher(line);
        if (!matcher.matches()) {
            throw new IllegalStateException("Not a well-formed endpoint heading (### METHOD /path): '" + line + "'");
        }
        return matcher.group(1) + " " + matcher.group(2);
    }

    /** The (method, path) pairs under {@code paths} in an OpenAPI document, as {@code "METHOD /path"}. */
    static Set<String> published(String json) {
        JsonNode paths = JsonMapper.builder().build().readTree(json).path("paths");
        Set<String> found = new TreeSet<>();
        for (Map.Entry<String, JsonNode> path : paths.properties()) {
            for (Map.Entry<String, JsonNode> operation : path.getValue().properties()) {
                String method = operation.getKey().toUpperCase(Locale.ROOT);
                if (METHODS.contains(method)) {
                    found.add(method + " " + path.getKey());
                }
            }
        }
        return found;
    }

    /** What differs, both ways, or an empty string when nothing does. */
    static String difference(Set<String> documented, Set<String> published) {
        List<String> parts = new ArrayList<>();
        Set<String> missing = new TreeSet<>(published);
        missing.removeAll(documented);
        if (!missing.isEmpty()) {
            parts.add("In openapi.json but missing from docs/API.md (add a '### METHOD /path' heading): " + missing);
        }
        Set<String> extra = new TreeSet<>(documented);
        extra.removeAll(published);
        if (!extra.isEmpty()) {
            parts.add("In docs/API.md but not in openapi.json (remove the heading, or regenerate openapi.json): "
                + extra);
        }
        return String.join("\n", parts);
    }
}
