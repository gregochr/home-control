package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class KnownTest {

    private record State(String a, String b) {
    }

    private record Members(Known<String> a, Known<String> b) {
    }

    private record Loose(String a) {
    }

    private record Other(Known<String> c) {
    }

    private record Failing(Known<String> a) {
        @Override
        public Known<String> a() {
            throw new UnsupportedOperationException("no");
        }
    }

    @Test
    void aSaidMemberMayBeNoneAndAnUnknownOneHasNoValue() {
        assertThat(Known.of(null)).isEqualTo(new Known<>(true, null));
        assertThat(Known.unknown()).isEqualTo(new Known<>(false, null));
        assertThatThrownBy(() -> new Known<>(false, "value")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whatIsMadeOfAMemberIsKnownOnlyIfItIs() {
        assertThat(Known.of("ab").map(String::length)).isEqualTo(Known.of(2));
        assertThat(Known.<String>of(null).map(String::length)).isEqualTo(Known.of(null));
        assertThat(Known.<String>unknown().map(String::length)).isEqualTo(Known.unknown());
        assertThat(Known.of("a").onlyIf(true)).isEqualTo(Known.of("a"));
        assertThat(Known.of("a").onlyIf(false)).isEqualTo(Known.unknown());
    }

    @Test
    void aMemberWorkedOutFromTwoNeedsBoth() {
        assertThat(Known.both(Known.of("a"), Known.of("b"), (a, b) -> a + b)).isEqualTo(Known.of("ab"));
        assertThat(Known.both(Known.<String>unknown(), Known.of("b"), (a, b) -> a + b)).isEqualTo(Known.unknown());
        assertThat(Known.both(Known.of("a"), Known.<String>unknown(), (a, b) -> a + b)).isEqualTo(Known.unknown());
    }

    @Test
    void theStateShowsAPlaceholderWithoutAValue() {
        assertThat(Known.of("a").orElse("-")).isEqualTo("a");
        assertThat(Known.<String>of(null).orElse("-")).isEqualTo("-");
        assertThat(Known.<String>unknown().orElse("-")).isEqualTo("-");
    }

    @Test
    void theUnknownMembersAreTakenFromTheMembersThemselves() {
        assertThat(Unknown.from(State.class, new Members(Known.of(null), Known.unknown())).names())
            .containsExactly("b");
        assertThat(Unknown.from(State.class, new Members(Known.of("x"), Known.of("y")))).isEqualTo(Unknown.NONE);
        assertThatThrownBy(() -> Unknown.from(State.class, new Loose("x")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Unknown.from(State.class, new Other(Known.unknown())))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMemberThatCannotBeReadIsAFaultNotAMemberSaid() {
        assertThatThrownBy(() -> Unknown.from(State.class, new Failing(Known.unknown())))
            .isInstanceOf(IllegalStateException.class);
    }
}
