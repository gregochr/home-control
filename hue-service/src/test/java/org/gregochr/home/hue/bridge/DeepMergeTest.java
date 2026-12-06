package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class DeepMergeTest {

    private static JsonNode json(String text) {
        return BridgeJson.mapper().readTree(text);
    }

    @Test
    void objectsMergeKeyByKey() {
        JsonNode merged = DeepMerge.merge(json("{\"a\":{\"b\":1,\"c\":2},\"d\":3}"), json("{\"a\":{\"c\":9,\"e\":4}}"));

        assertThat(merged).isEqualTo(json("{\"a\":{\"b\":1,\"c\":9,\"e\":4},\"d\":3}"));
    }

    @Test
    void arraysAndScalarsReplace() {
        JsonNode merged = DeepMerge.merge(json("{\"list\":[1,2,3],\"x\":1}"), json("{\"list\":[9],\"x\":\"s\"}"));

        assertThat(merged).isEqualTo(json("{\"list\":[9],\"x\":\"s\"}"));
    }

    @Test
    void anObjectReplacesAScalarAndAScalarReplacesAnObject() {
        assertThat(DeepMerge.merge(json("{\"a\":1}"), json("{\"a\":{\"b\":2}}"))).isEqualTo(json("{\"a\":{\"b\":2}}"));
        assertThat(DeepMerge.merge(json("{\"a\":{\"b\":2}}"), json("{\"a\":1}"))).isEqualTo(json("{\"a\":1}"));
    }

    @Test
    void aNullReplaces() {
        assertThat(DeepMerge.merge(json("{\"a\":{\"b\":2}}"), json("{\"a\":{\"b\":null}}")))
            .isEqualTo(json("{\"a\":{\"b\":null}}"));
    }

    @Test
    void aNonObjectBaseIsReplacedByTheDelta() {
        assertThat(DeepMerge.merge(json("[1]"), json("{\"a\":1}"))).isEqualTo(json("{\"a\":1}"));
        assertThat(DeepMerge.merge(json("{\"a\":1}"), json("[1]"))).isEqualTo(json("[1]"));
    }

    @Test
    void neitherArgumentIsChangedAndTheResultSharesNothingWithThem() {
        JsonNode base = json("{\"a\":{\"b\":1}}");
        JsonNode delta = json("{\"a\":{\"c\":2},\"n\":{\"m\":1}}");

        JsonNode merged = DeepMerge.merge(base, delta);
        ((tools.jackson.databind.node.ObjectNode) merged.path("n")).put("m", 99);
        ((tools.jackson.databind.node.ObjectNode) merged.path("a")).put("b", 99);

        assertThat(base).isEqualTo(json("{\"a\":{\"b\":1}}"));
        assertThat(delta).isEqualTo(json("{\"a\":{\"c\":2},\"n\":{\"m\":1}}"));
    }
}
