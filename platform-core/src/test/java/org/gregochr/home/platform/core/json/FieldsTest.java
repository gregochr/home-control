package org.gregochr.home.platform.core.json;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class FieldsTest {

    private static final JsonMapper MAPPER = Json.mapper(1_048_576L, 32);

    private static JsonNode parse(String json) {
        return MAPPER.readTree(json);
    }

    @Test
    void aBooleanIsReadAndAnythingElseIsNull() {
        JsonNode node = parse("{\"yes\":true,\"no\":false,\"text\":\"true\",\"number\":1,\"nil\":null}");

        assertThat(Fields.bool(node, "yes")).isTrue();
        assertThat(Fields.bool(node, "no")).isFalse();
        assertThat(Fields.bool(node, "text")).isNull();
        assertThat(Fields.bool(node, "number")).isNull();
        assertThat(Fields.bool(node, "nil")).isNull();
        assertThat(Fields.bool(node, "missing")).isNull();
    }

    @Test
    void isTrueIsTrueOnlyForABooleanTrue() {
        JsonNode node = parse("{\"yes\":true,\"no\":false,\"text\":\"true\"}");

        assertThat(Fields.isTrue(node, "yes")).isTrue();
        assertThat(Fields.isTrue(node, "no")).isFalse();
        assertThat(Fields.isTrue(node, "text")).isFalse();
        assertThat(Fields.isTrue(node, "missing")).isFalse();
    }

    @Test
    void aDecimalIsAFloatOrAnIntegerThatFitsALong() {
        JsonNode node = parse("{\"float\":40.5,\"int\":60,\"long\":9000000000,\"text\":\"1\",\"nil\":null}");

        assertThat(Fields.decimal(node, "float")).isEqualTo(40.5);
        assertThat(Fields.decimal(node, "int")).isEqualTo(60.0);
        assertThat(Fields.decimal(node, "long")).isEqualTo(9_000_000_000.0);
        assertThat(Fields.decimal(node, "text")).isNull();
        assertThat(Fields.decimal(node, "nil")).isNull();
        assertThat(Fields.decimal(node, "missing")).isNull();
    }

    @Test
    void anIntegerOfHundredsOfDigitsAndAnInfiniteFloatAreNull() {
        String digits = "9".repeat(300);
        JsonNode node = parse("{\"huge\":" + digits + ",\"infinite\":1e999}");

        assertThat(Fields.decimal(node, "huge")).isNull();
        assertThat(Fields.decimal(node, "infinite")).isNull();
    }

    @Test
    void anIntegerMustFitAnInt() {
        JsonNode node = parse("{\"small\":-3,\"max\":2147483647,\"over\":2147483648,\"float\":1.5,\"text\":\"3\"}");

        assertThat(Fields.integer(node, "small")).isEqualTo(-3);
        assertThat(Fields.integer(node, "max")).isEqualTo(Integer.MAX_VALUE);
        assertThat(Fields.integer(node, "over")).isNull();
        assertThat(Fields.integer(node, "float")).isNull();
        assertThat(Fields.integer(node, "text")).isNull();
        assertThat(Fields.integer(node, "missing")).isNull();
    }

    @Test
    void textIsCleanedAndCutAtTwoHundredCodePoints() {
        JsonNode node = parse("{\"clean\":\"Lounge\",\"dirty\":\"a$(b)\\u0007c\",\"long\":\"" + "x".repeat(250)
            + "\",\"exact\":\"" + "y".repeat(200) + "\",\"number\":1}");

        assertThat(Fields.text(node, "clean")).isEqualTo("Lounge");
        assertThat(Fields.text(node, "dirty")).isEqualTo("ab)c");
        assertThat(Fields.text(node, "long")).hasSize(Fields.TEXT_MAX);
        assertThat(Fields.text(node, "exact")).hasSize(200);
        assertThat(Fields.text(node, "number")).isNull();
        assertThat(Fields.text(node, "missing")).isNull();
    }

    @Test
    void aListOfStringsIsReadAndCleanedElementByElement() {
        JsonNode node = parse("{\"members\":[\"bed1\",\"lounge$(x)\"],\"empty\":[]}");

        assertThat(Fields.strings(node, "members")).containsExactly("bed1", "loungex)");
        assertThat(Fields.strings(node, "empty")).isEmpty();
    }

    @Test
    void aListThatIsNotAllStringsOrNotAListIsNull() {
        JsonNode node = parse("{\"mixed\":[\"a\",1],\"object\":{},\"text\":\"a\",\"nil\":null}");

        assertThat(Fields.strings(node, "mixed")).isNull();
        assertThat(Fields.strings(node, "object")).isNull();
        assertThat(Fields.strings(node, "text")).isNull();
        assertThat(Fields.strings(node, "nil")).isNull();
        assertThat(Fields.strings(node, "missing")).isNull();
    }

    @Test
    void aListMayHoldTheBoundButNotOneMore() {
        assertThat(Fields.strings(parse("{\"a\":" + array(Fields.LIST_MAX) + "}"), "a")).hasSize(Fields.LIST_MAX);
        assertThat(Fields.strings(parse("{\"a\":" + array(Fields.LIST_MAX + 1) + "}"), "a")).isNull();
    }

    private static String array(int size) {
        List<String> elements = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            elements.add("\"k" + index + "\"");
        }
        return "[" + String.join(",", elements) + "]";
    }
}
