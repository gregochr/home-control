package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.node.ObjectNode;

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
        {"a":null}      | {}                 | true
        {"a":{"b":null}} | {"a":{}}          | true
        {"a":[{"b":null}]} | {"a":[{}]}      | true
        {"a":[null]}    | {"a":[]}           | false
        {"a":{}}        | {}                 | false
        """)
    void statesAreComparedByValueWithNullTheSameAsMissing(String one, String other, boolean same) {
        assertThat(StateJson.same(StateJson.state(one), StateJson.state(other))).isEqualTo(same);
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
        assertThat(StateJson.state("[1]")).isNull();
        assertThat(StateJson.state("not json")).isNull();
        assertThat(StateJson.reported(StateJson.state("{\"reported\":null}"))).isNull();
        assertThat(StateJson.reported(StateJson.state("{}"))).isNull();
        assertThat(StateJson.reported(StateJson.state("{\"reported\":{\"a\":null}}"))).isEmpty();
        assertThat(StateJson.names("not json")).isEmpty();
        assertThat(StateJson.object("[1]")).isEmpty();
        assertThat(StateJson.object(null)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        null                                  | false
        {"commandId":"r","state":"running"}   | true
        {"commandId":"r","state":"ending"}    | true
        {"commandId":"r","state":"scheduled"} | false
        """)
    void aRampIsAtWorkUnlessItIsOnlyScheduled(String ramp, boolean ramping) {
        assertThat(StateJson.ramping(StateJson.state("{\"ramp\":" + ramp + "}"))).isEqualTo(ramping);
    }

    /** Columns: what was reported then and now, the ramp's command then and now, and whether any ramp runs. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        {"volume":1}     | {"volume":2}     | r    | r    | false | true
        {"volume":1}     | {"volume":2}     | r    | s    | false | false
        {"volume":1}     | {"volume":2}     | null | null | true  | false
        {"mirek":1}      | {"mirek":2}      | null | null | true  | true
        {"brightness":1} | {"brightness":2} | null | null | false | false
        "a"              | "a"              | r    | r    | false | true
        "a"              | "b"              | r    | r    | false | false
        """)
    void onlyALevelMayDiffer(String then, String now, String before, String after, boolean serviceRamping,
            boolean only) {
        assertThat(StateJson.onlyALevelMoved(ramped(then, before), ramped(now, after), serviceRamping))
            .isEqualTo(only);
    }

    private static ObjectNode ramped(String reported, String command) {
        String ramp = "null".equals(command) ? "null" : "{\"commandId\":\"" + command + "\"}";
        return StateJson.state("{\"reported\":" + reported + ",\"ramp\":" + ramp + "}");
    }

    @Test
    void nothingIsThinnedAgainstAStoredStateThatCannotBeRead() {
        assertThat(StateJson.onlyALevelMoved(null, StateJson.state("{}"), true)).isFalse();
    }
}
