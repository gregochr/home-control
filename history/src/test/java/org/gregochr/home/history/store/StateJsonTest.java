package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** States are compared as JSON values and cut out as written. */
class StateJsonTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        {"a":1,"b":2}   | {"b":2.0,"a":1.00} | true
        {"a":1}         | {"a":1,"b":2}      | false
        {"a":1,"b":2}   | {"a":1,"c":2}      | false
        {"a":1}         | {"a":"1"}          | false
        {"a":[1,2]}     | {"a":[1.0,2]}      | true
        {"a":[1,2]}     | {"a":[1]}          | false
        {"a":[1,2]}     | {"a":[2,1]}        | false
        {"a":[1]}       | {"a":{"0":1}}      | false
        {"art":"x"}     | {"art":null}       | true
        "x"             | "x"                | true
        1               | {"a":1}            | false
        """)
    void reportedIsComparedByValue(String one, String other, boolean same) {
        assertThat(StateJson.sameReported(one, other)).isEqualTo(same);
    }

    @Test
    void membersAreCutOutAsTheyWereWritten() {
        String json = "{ \"a\" : 1.50 ,\"b\":\"x,}\", \"c\":{ \"d\":[1, 2] },\"e\":null,\"f\":true}";

        assertThat(StateJson.members(json)).containsExactly(Map.entry("a", "1.50"), Map.entry("b", "\"x,}\""),
            Map.entry("c", "{ \"d\":[1, 2] }"), Map.entry("e", "null"), Map.entry("f", "true"));
    }

    @Test
    void whatCannotBeReadHasNoMembers() {
        assertThat(StateJson.members("[1]")).isEmpty();
        assertThat(StateJson.members("{\"a\":")).isEmpty();
        assertThat(StateJson.reported("{\"reported\":null}")).isNull();
        assertThat(StateJson.reported("{}")).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        {"reported":{"volume":1},"ramp":{"commandId":"r"}} | {"reported":{"volume":2},"ramp":{"commandId":"r"}} | true
        {"reported":{"volume":1},"ramp":{"commandId":"r"}} | {"reported":{"volume":2},"ramp":{"commandId":"s"}} | false
        {"reported":{"volume":1},"ramp":null}              | {"reported":{"volume":2},"ramp":null}              | false
        {"reported":"a","ramp":{"commandId":"r"}}          | {"reported":"a","ramp":{"commandId":"r"}}          | true
        {"reported":"a","ramp":{"commandId":"r"}}          | {"reported":"b","ramp":{"commandId":"r"}}          | false
        """)
    void onlyTheLevelsOfOneRampMayDiffer(String last, String next, boolean only) {
        assertThat(StateJson.onlyTheRampMoved(last, next)).isEqualTo(only);
    }
}
