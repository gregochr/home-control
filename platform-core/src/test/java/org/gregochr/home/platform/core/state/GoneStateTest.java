package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GoneStateTest {

    @Test
    void aGoneStateIsOfflineAndGoneAndKeepsOnlyItsId() {
        GoneState gone = GoneState.of("abc");

        assertThat(gone).isEqualTo(new GoneState("abc", false, true));
        assertThat(gone.online()).isFalse();
        assertThat(gone.gone()).isTrue();
    }

    @Test
    void itIsAReportedOnlineStateAndWritesExactlyTheReservedMembersAndItsId() {
        ReportsOnline reported = GoneState.of("abc");

        assertThat(reported.online()).isFalse();
        assertThat(JsonMapper.builder().build().writeValueAsString(reported))
            .isEqualTo("{\"id\":\"abc\",\"online\":false,\"gone\":true}");
    }
}
