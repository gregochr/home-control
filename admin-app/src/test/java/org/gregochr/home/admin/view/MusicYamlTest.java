package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;

/**
 * The lines the page offers are read back with the YAML reader music-service uses, {@code compose} into nodes, and
 * each name must be exactly what was written. The shape is the one of {@code music.example.yaml}.
 */
class MusicYamlTest {

    private static final String ID = "pl.0123456789abcdef0123456789abcdef";

    private static Map<String, Node> fields(Node node) {
        Map<String, Node> fields = new java.util.LinkedHashMap<>();
        for (NodeTuple tuple : ((MappingNode) node).getValue()) {
            fields.put(((ScalarNode) tuple.getKeyNode()).getValue(), tuple.getValueNode());
        }
        return fields;
    }

    private static Node compose(String text) {
        return new Yaml().compose(new StringReader(text));
    }

    private static String scalar(Node node) {
        return ((ScalarNode) node).getValue();
    }

    static java.util.List<String> hostileNames() {
        return java.util.List.of("Plain", "She said \"hi\"", "a: b", "# not a comment", "- dash", "!tag", "&anchor",
            "*alias", "{braces}", "[list]", "'single'", "back\\slash", "ends with \\", "line\nbreak", "cr\rlf",
            "tab\there", "nul\u0000", "bell\u0007", "del\u007F", "nel\u0085", "ls\u2028", "ps\u2029", "bom\uFEFF",
            "c1\u009F", "nbsp\u00A0", "emoji \uD83C\uDFB5 note", "private\uE000", "lone\uD800", "odd\uFFFE",
            "yes", "null", "~", "true", "on", "123", "1.5", "  padded  ", "|", ">", "%YAML", "@", "`", "?",
            "key: value # and more");
    }

    @ParameterizedTest
    @MethodSource("hostileNames")
    void aNameReadsBackAsExactlyThatName(String name) {
        String file = "entries:\n" + MusicYaml.entry("an_entry", name, "apple-music", "album", "1234567890");

        Map<String, Node> entry = fields(fields(fields(compose(file)).get("entries")).get("an_entry"));

        assertThat(scalar(entry.get("name"))).isEqualTo(name);
    }

    /** Each edge of what is written as itself and what is escaped. Reading back alone would not tell the two apart. */
    @ParameterizedTest
    @ValueSource(ints = {' ', '~', 0xA0, 0xD7FF, 0xE000, 0x2027, 0x202A, 0xFEFE, 0xFF00, 0xFFFD, 0x10000, 0x1F3B5})
    void aPrintableCharacterAtAnEdgeIsWrittenAsItself(int point) {
        assertThat(MusicYaml.quote(Character.toString(point))).isEqualTo("\"" + Character.toString(point) + "\"");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 0x1F, 0x7F, 0x9F, 0xD800, 0xDFFF, 0x2028, 0x2029, 0xFEFF, 0xFFFE, 0xFFFF})
    void anUnprintableCharacterAtAnEdgeIsEscaped(int point) {
        assertThat(MusicYaml.quote(String.valueOf((char) point)))
            .isEqualTo("\"\\u" + String.format("%04X", point) + "\"");
    }

    @Test
    void theItemReadsBackAsTextAndTheShapeIsTheExamplesOwn() throws IOException {
        String file = "entries:\n" + MusicYaml.entry("an_entry", "An album", "apple-music", "album", "1234567890")
            + MusicYaml.entry("null", "Null", "apple-music", "playlist", ID);

        Map<String, Node> entries = fields(fields(compose(file)).get("entries"));

        assertThat(entries).containsOnlyKeys("an_entry", "null");
        Map<String, Node> item = fields(fields(entries.get("an_entry")).get("item"));
        assertThat(item).containsOnlyKeys("provider", "type", "id");
        assertThat(scalar(item.get("provider"))).isEqualTo("apple-music");
        assertThat(scalar(item.get("type"))).isEqualTo("album");
        assertThat(scalar(item.get("id"))).isEqualTo("1234567890");
        Map<String, Node> example = fields(fields(compose(Files.readString(Path.of("..", "music.example.yaml"))))
            .get("entries"));
        assertThat(fields(entries.get("an_entry")).keySet()).isEqualTo(fields(example.get("album")).keySet());
        assertThat(item.keySet()).isEqualTo(fields(fields(example.get("album")).get("item")).keySet());
    }

    @Test
    void theKeyNullAndTheKeyOnAreQuotedSoTheyAreText() {
        Set<String> found = new HashSet<>();
        for (String key : new String[] {"null", "on", "yes"}) {
            Object loaded = new Yaml().load("entries:\n" + MusicYaml.entry(key, "x", "a", "b", "c"));
            ((Map<?, ?>) ((Map<?, ?>) loaded).get("entries")).keySet().forEach(k -> found.add((String) k));
        }

        assertThat(found).containsExactlyInAnyOrder("null", "on", "yes");
    }

    @Test
    void aNamelessLinkSaysToGiveItAName() {
        String lines = MusicYaml.entry("playlist", "", "apple-music", "playlist", ID);

        assertThat(lines).contains("    name: \"\"" + MusicYaml.NAME_COMMENT + "\n");
        assertThat(MusicYaml.entry("playlist", "x", "apple-music", "playlist", ID)).doesNotContain("#");
    }

    @Test
    void theLinesAreIndentedToGoUnderEntries() {
        assertThat(MusicYaml.entry("a", "A", "p", "t", "i"))
            .isEqualTo("  \"a\":\n    name: \"A\"\n    item: {provider: \"p\", type: \"t\", id: \"i\"}\n");
    }
}
