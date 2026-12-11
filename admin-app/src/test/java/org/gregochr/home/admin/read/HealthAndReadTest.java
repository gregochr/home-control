package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.admin.testing.Bodies;
import org.junit.jupiter.api.Test;

class HealthAndReadTest {

    @Test
    void aHealthStatusIsRead() {
        assertThat(HealthReader.read(Bodies.tree("{\"status\":\"UP\",\"groups\":[\"liveness\"]}")))
            .isEqualTo(new Read.Got<>(new Health("UP")));
        assertThat(((Read.Got<Health>) HealthReader.read(Bodies.tree("{\"status\":\"DOWN\"}"))).value().up())
            .isFalse();
        assertThat(new Health("UP").up()).isTrue();
        assertThat(new Health("up").up()).isFalse();
    }

    @Test
    void aHealthBodyWithNoStatusIsEmptyAndNotUp() {
        Read<Health> read = HealthReader.read(Bodies.tree("{\"status\":5}"));

        assertThat(read).isEqualTo(new Read.Got<>(new Health("")));
        assertThat(((Read.Got<Health>) read).value().up()).isFalse();
    }

    @Test
    void aHealthBodyThatIsNotAnObjectIsBadJson() {
        assertThat(HealthReader.read(Bodies.tree("[]"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void aGotAndAMissingRefuseNull() {
        assertThatThrownBy(() -> new Read.Got<String>(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Read.Missing<String>(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theStatusReasonNamesTheStatus() {
        assertThat(Read.statusWhy(403)).isEqualTo("status 403");
    }

    @Test
    void flatMapCarriesOnWithAValueAndKeepsTheReasonOtherwise() {
        Read<String> got = new Read.Got<>("a");
        Read<String> missing = new Read.Missing<>(Read.TIMEOUT);

        assertThat(got.<Integer>flatMap(value -> new Read.Got<>(value.length()))).isEqualTo(new Read.Got<>(1));
        assertThat(got.<Integer>flatMap(value -> new Read.Missing<>(Read.BAD_JSON)))
            .isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(missing.<Integer>flatMap(value -> new Read.Got<>(1))).isEqualTo(new Read.Missing<>("timeout"));
    }

    @Test
    void theReasonsAreTheDocumentedWords() {
        assertThat(Read.TIMEOUT).isEqualTo("timeout");
        assertThat(Read.UNREACHABLE).isEqualTo("unreachable");
        assertThat(Read.TOO_LARGE).isEqualTo("too-large");
        assertThat(Read.BAD_JSON).isEqualTo("bad-json");
    }

    @Test
    void theRecordsCopyTheirLists() {
        java.util.List<SonosRoom> rooms = new java.util.ArrayList<>();
        SonosState state = new SonosState(SonosHome.UNKNOWN, rooms);
        rooms.add(null);

        assertThat(state.rooms()).isEmpty();
        assertThatThrownBy(() -> new SonosState(null, java.util.List.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new HueState(null, java.util.List.of())).isInstanceOf(NullPointerException.class);
        assertThat(new HueState(HueHome.UNKNOWN, java.util.List.of()).groups()).isEmpty();
        assertThat(new Catalogue(new java.util.ArrayList<>()).entries()).isEmpty();
    }
}
