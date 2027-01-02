package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class KnownTest {

    private record State(String a, String b) {
    }

    private record Members(Known<String> a, Known<String> b) {
    }

    private record Flag(boolean a) {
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
    void aMemberIsSaidOrNotAndShowsItsValueEitherWay() {
        assertThat(Known.of(null)).isEqualTo(new Known<>(true, null));
        assertThat(Known.unknown()).isEqualTo(new Known<>(false, null));
        assertThat(Known.of("a").onlyIf(true)).isEqualTo(Known.of("a"));
        assertThat(Known.of("a").onlyIf(false)).isEqualTo(new Known<>(false, "a"));
        assertThat(Known.<String>unknown().onlyIf(true)).isEqualTo(Known.unknown());
        assertThat(Known.<String>unknown().onlyIf(false)).isEqualTo(Known.unknown());
    }

    @Test
    void whatIsMadeOfAMemberIsStoodByOnlyIfItIs() {
        assertThat(Known.of("ab").map(String::length)).isEqualTo(Known.of(2));
        assertThat(Known.<String>of(null).map(String::length)).isEqualTo(Known.of(null));
        assertThat(Known.of("ab").onlyIf(false).map(String::length)).isEqualTo(new Known<>(false, 2));
    }

    @Test
    void theStateShowsAPlaceholderWithoutAValue() {
        assertThat(Known.of("a").orElse("-")).isEqualTo("a");
        assertThat(Known.<String>of(null).orElse("-")).isEqualTo("-");
        assertThat(Known.<String>unknown().orElse("-")).isEqualTo("-");
        assertThat(Known.of("a").onlyIf(false).orElse("-")).isEqualTo("a");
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
    void aMemberThatCannotBeNullCannotBeSaidToBeNone() {
        assertThatThrownBy(() -> Unknown.from(Flag.class, new Members(Known.of(null), Known.of("b"))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(Unknown.from(Flag.class, new Members(Known.unknown(), Known.of("b"))).names()).containsExactly("a");
    }

    @Test
    void aMemberThatCannotBeReadIsAFaultNotAMemberSaid() {
        assertThatThrownBy(() -> Unknown.from(State.class, new Failing(Known.unknown())))
            .isInstanceOf(IllegalStateException.class);
    }

    private record Mixed(boolean a, String b) {
    }

    @Test
    void onlyTheMemberThatCannotBeNullIsHeldToHavingAValue() {
        assertThat(Unknown.from(Mixed.class, new Members(Known.of("true"), Known.of(null)))).isEqualTo(Unknown.NONE);
    }

    @Test
    void aMemberIsKnownToBeAValueOnlyWhenItIsSaidAndEqual() {
        assertThat(Known.of(false).isKnown(false)).isTrue();
        assertThat(Known.of(false).isKnown(true)).isFalse();
        assertThat(new Known<>(false, false).isKnown(false)).isFalse();
        assertThat(Known.<Boolean>unknown().isKnown(null)).isFalse();
    }
}
