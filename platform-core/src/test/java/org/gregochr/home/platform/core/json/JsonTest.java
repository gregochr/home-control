package org.gregochr.home.platform.core.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.databind.json.JsonMapper;

class JsonTest {

    /** A bean with one property, to show that an unknown one is ignored. */
    record Known(String name) {
    }

    @Test
    void unknownPropertiesAreIgnoredEverywhere() {
        JsonMapper mapper = Json.mapper(1_000L, 8);

        assertThat(mapper.readValue("{\"name\":\"a\",\"extra\":{\"deep\":[1,2]}}", Known.class))
            .isEqualTo(new Known("a"));
    }

    @Test
    void aDocumentOverTheLengthLimitIsRefusedAndOneAtItIsRead() {
        JsonMapper mapper = Json.mapper(20L, 8);
        String atTheLimit = "{\"a\":\"" + "x".repeat(20 - 8) + "\"}";
        String overTheLimit = "{\"a\":\"" + "x".repeat(20 - 7) + "\"}";

        assertThat(atTheLimit).hasSize(20);
        assertThat(mapper.readTree(atTheLimit).path("a").stringValue()).hasSize(12);
        assertThatThrownBy(() -> mapper.readTree(overTheLimit)).isInstanceOf(StreamConstraintsException.class);
    }

    @Test
    void aDocumentNestedPastTheDepthLimitIsRefusedAndOneAtItIsRead() {
        JsonMapper mapper = Json.mapper(10_000L, 3);

        assertThat(mapper.readTree("[[[1]]]").size()).isEqualTo(1);
        assertThatThrownBy(() -> mapper.readTree("[[[[1]]]]")).isInstanceOf(StreamConstraintsException.class);
    }

    @Test
    void aLimitThatIsNotPositiveIsRefused() {
        assertThatThrownBy(() -> Json.mapper(0L, 8)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Json.mapper(-1L, 8)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Json.mapper(10L, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Json.mapper(10L, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Json.mapper(1L, 1)).isNotNull();
    }

    @Test
    void eachCallMakesItsOwnMapperWithItsOwnLimits() {
        JsonMapper tight = Json.mapper(10L, 2);
        JsonMapper loose = Json.mapper(1_000L, 32);

        assertThat(tight).isNotSameAs(loose);
        assertThatThrownBy(() -> tight.readTree("{\"a\":\"0123456789\"}"))
            .isInstanceOf(StreamConstraintsException.class);
        assertThat(loose.readTree("{\"a\":\"0123456789\"}").path("a").stringValue()).isEqualTo("0123456789");
    }
    @Test
    void anUnjudgingMapperKeepsNoTableOfNames() {
        assertThat(Json.unjudging(4_000L).tokenStreamFactory()
            .isEnabled(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES)).isFalse();
    }

    @Test
    void anUnjudgingMapperIsLimitedByTheDocumentsSizeAndAVeryGreatDepth() {
        JsonMapper mapper = Json.unjudging(4_000L);
        String deep = "[".repeat(1_500) + "]".repeat(1_500);

        assertThat(mapper.readTree(deep).size()).isEqualTo(1);
        assertThatThrownBy(() -> mapper.readTree("\"" + "x".repeat(4_000) + "\""))
            .isInstanceOf(StreamConstraintsException.class);
        assertThatThrownBy(() -> Json.unjudging(0L)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("limit");
    }
}
