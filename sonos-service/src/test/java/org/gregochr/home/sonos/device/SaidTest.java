package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** What the device types hold as said (ADR-0045), as tables. */
class SaidTest {

    private static final Known<Boolean> YES = Known.of(true);
    private static final Known<Boolean> NO = Known.of(false);
    private static final Known<Boolean> UNSAID = Known.unknown();
    private static final Known<Boolean> ONCE_YES = new Known<>(false, true);
    private static final Known<Boolean> ONCE_NO = new Known<>(false, false);

    private static Stream<Arguments> usable() {
        return Stream.of(
            // reachable, refuses, usable as said
            Arguments.of(YES, NO, YES),
            Arguments.of(YES, YES, NO),
            Arguments.of(NO, NO, NO),
            Arguments.of(NO, UNSAID, NO),
            Arguments.of(UNSAID, YES, NO),
            Arguments.of(UNSAID, NO, new Known<>(false, false)),
            Arguments.of(YES, UNSAID, new Known<>(false, true)),
            Arguments.of(ONCE_YES, NO, new Known<>(false, true)),
            Arguments.of(YES, ONCE_NO, new Known<>(false, true)),
            // a value that is shown and not said decides nothing
            Arguments.of(ONCE_NO, NO, new Known<>(false, false)),
            Arguments.of(ONCE_NO, UNSAID, new Known<>(false, false)),
            Arguments.of(UNSAID, ONCE_YES, new Known<>(false, false)),
            Arguments.of(YES, ONCE_YES, new Known<>(false, false)));
    }

    @ParameterizedTest
    @MethodSource("usable")
    void aPlayerIsSaidToBeUsableOrNotOnlyWhenThatIsKnown(Known<Boolean> reachable, Known<Boolean> refuses,
            Known<Boolean> expected) {
        assertThat(new PlayerStatus(reachable, refuses).saidUsable()).isEqualTo(expected);
    }

    private static Stream<Arguments> contradictions() {
        String first = "x-rincon:" + FakeIds.player(1).uuid();
        String third = "x-rincon:" + FakeIds.player(3).uuid();
        return Stream.of(
            // source, address, player, coordinator, contradicts
            Arguments.of(null, "", 2, 1, false),
            Arguments.of(SourceKind.MEMBER, null, 1, 1, false),
            Arguments.of(SourceKind.MEMBER, first, 1, 1, true),
            Arguments.of(SourceKind.NONE, "", 1, 1, false),
            Arguments.of(SourceKind.MEMBER, first, 2, 1, false),
            Arguments.of(SourceKind.MEMBER, third, 2, 1, true),
            Arguments.of(SourceKind.NONE, "", 2, 1, true),
            Arguments.of(SourceKind.QUEUE, first, 2, 1, true));
    }

    @ParameterizedTest
    @MethodSource("contradictions")
    void aPlayersOwnWordContradictsTheTopologyWhenTheyDisagreeAboutWhoLeads(SourceKind source, String uri,
            int player, int coordinator, boolean contradicts) {
        assertThat(Following.contradicts(source, uri, FakeIds.player(player), FakeIds.player(coordinator)))
            .isEqualTo(contradicts);
    }

    private static Stream<Arguments> silences() {
        return Stream.of(Arguments.of(Known.of(true), true), Arguments.of(Known.of(false), false),
            Arguments.of(Known.<Boolean>unknown(), false));
    }

    @ParameterizedTest
    @MethodSource("silences")
    void eventsAreSilentOnlyIfTheyAreKnownToBe(Known<Boolean> silence, boolean silent) {
        HouseholdStatus status = new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN, List.of(), null, 0,
            silence, false, true);

        assertThat(status.eventsSilent()).isEqualTo(silent);
    }
}
