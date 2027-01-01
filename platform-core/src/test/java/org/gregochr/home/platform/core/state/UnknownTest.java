package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class UnknownTest {

    private record Lamp(boolean online, Integer level, @JsonInclude(JsonInclude.Include.NON_EMPTY) Unknown unknown) {
    }

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void theNamesAreSortedAndEachOnce() {
        assertThat(Unknown.of(Lamp.class, List.of("online", "level", "online")).names())
            .containsExactly("level", "online");
    }

    @Test
    void itIsWrittenAsAListOfNamesAndLeftOutWhenEmpty() {
        assertThat(mapper.writeValueAsString(new Lamp(false, null, Unknown.of(Lamp.class, List.of("level")))))
            .isEqualTo("{\"online\":false,\"level\":null,\"unknown\":[\"level\"]}");
        assertThat(mapper.writeValueAsString(new Lamp(true, 3, Unknown.of(Lamp.class, List.of()))))
            .isEqualTo("{\"online\":true,\"level\":3}");
    }

    @Test
    void onlyAMemberOfTheStateCanBeNamed() {
        assertThatThrownBy(() -> Unknown.of(Lamp.class, List.of("colour")))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("Not a member of Lamp: colour");
        assertThatThrownBy(() -> Unknown.of(Lamp.class, List.of("unknown")))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
