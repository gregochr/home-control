package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** What a player's parts hold as lost, by the service that is lost or heard again (ADR-0045). */
class PlayerPartsHeardTest {

    private static final String QUEUE = "x-rincon-queue:RINCON_00000000000101400#0";
    private static final String STATION = "x-rincon-mp3radio://radio.invalid/one";

    private static PlayerReport loaded(String uri, String enqueued) {
        return new PlayerReport(null, uri, uri == null ? null : SourceKind.QUEUE, null, null, null,
            TrackState.ABSENT, null, null, null, null, enqueued);
    }

    private static Stream<Arguments> losses() {
        return Stream.of(
            Arguments.of(EventService.AV_TRANSPORT, true, false, true),
            Arguments.of(EventService.RENDERING_CONTROL, false, true, false),
            Arguments.of(EventService.ZONE_GROUP_TOPOLOGY, false, false, false),
            Arguments.of(EventService.CONTENT_DIRECTORY, false, false, false));
    }

    @ParameterizedTest
    @MethodSource("losses")
    void aLossTakesOnlyWhatItsServiceTells(EventService service, boolean av, boolean rc, boolean origin) {
        assertThat(PlayerParts.EMPTY.lost(service).heard())
            .isEqualTo(new PlayerParts.Heard(av, rc, origin, false));
    }

    @Test
    void aSecondLossForgetsNothingTheFirstLost() {
        PlayerParts.Heard both = new PlayerParts.Heard(true, true, true, false);

        assertThat(PlayerParts.EMPTY.lost(EventService.AV_TRANSPORT).lost(EventService.RENDERING_CONTROL).heard())
            .isEqualTo(both);
        assertThat(PlayerParts.EMPTY.lost(EventService.RENDERING_CONTROL).lost(EventService.AV_TRANSPORT).heard())
            .isEqualTo(both);
    }

    private static Stream<Arguments> recoveries() {
        return Stream.of(
            Arguments.of(EventService.AV_TRANSPORT, false, true),
            Arguments.of(EventService.RENDERING_CONTROL, true, false),
            Arguments.of(EventService.ZONE_GROUP_TOPOLOGY, true, true));
    }

    @ParameterizedTest
    @MethodSource("recoveries")
    void aWholeReadGivesBackOnlyItsOwnService(EventService service, boolean av, boolean rc) {
        assertThat(PlayerParts.EMPTY.unheard().heardWhole(service).heard())
            .isEqualTo(new PlayerParts.Heard(av, rc, true, false));
        assertThat(PlayerParts.EMPTY.heardWhole(service).heard()).isEqualTo(PlayerParts.Heard.ALL);
    }

    @Test
    void onlyAnEventThatSaysTheOriginGivesItBack() {
        PlayerParts lost = PlayerParts.EMPTY.lost(EventService.AV_TRANSPORT);

        assertThat(lost.merge(loaded(QUEUE, null)).heard().originLost()).isTrue();
        assertThat(lost.merge(loaded(QUEUE, STATION)).heard().originLost()).isFalse();
        assertThat(PlayerParts.EMPTY.merge(loaded(QUEUE, null)).heard().originLost()).isFalse();
    }

    /** A member's address names its leader, not media: it is not kept among the addresses found loaded. */
    @Test
    void thatAPlayerFollowsAnotherIsNoAddressFoundLoaded() {
        HeardPlayers players = new HeardPlayers(uri -> uri);
        String joined = "x-rincon:RINCON_00000000000201400";

        players.reported(FakeIds.player(1), loaded(joined, null));

        assertThat(players.sent().wasFound(MediaUris.key(joined))).isFalse();
    }

    @Test
    void aReportWithNoWordOfTheTrackSaysNothingOfIt() {
        assertThat(PlayerParts.EMPTY.merge(loaded(STATION, null)).trackSaid()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "queue, false, false, true",
        "queue, true, false, false",
        "station, true, false, true",
        "queue, false, true, false",
        "station, false, true, false",
        "-, false, false, false"})
    void whatAPlayerPlaysFromIsHeardUnlessItMayHaveChangedUnheard(String kind, boolean originLost, boolean avLost,
            boolean heard) {
        String uri = kind == null ? null : "queue".equals(kind) ? QUEUE : STATION;
        PlayerParts known = PlayerParts.EMPTY.merge(loaded(uri, STATION));
        PlayerParts parts = new PlayerParts(null, known.avTransportUri(), known.source(), null, null, null, null,
            null, null, known.enqueuedUri(), false, false,
            new PlayerParts.Heard(avLost, false, originLost, known.heard().loadedOnce()));

        assertThat(parts.mediaHeard()).isEqualTo(heard);
    }

    /** A queue's source said later is not the first word of what is loaded, so it finds nothing. */
    @Test
    void onlyTheFirstWordOfWhatIsLoadedFindsItAndOnlyIfThatNamesTheMedia() {
        PlayerParts silent = PlayerParts.EMPTY.merge(loaded(QUEUE, null));
        PlayerParts first = silent.merge(loaded(QUEUE, STATION));
        PlayerParts again = first.merge(loaded(QUEUE, STATION));

        assertThat(silent.foundSince(PlayerParts.EMPTY)).isEmpty();
        assertThat(first.foundSince(silent)).isEmpty();
        assertThat(again.foundSince(first)).isEmpty();
        assertThat(PlayerParts.EMPTY.merge(loaded(QUEUE, STATION)).foundSince(PlayerParts.EMPTY))
            .contains(MediaUris.key(STATION));
    }
    @Test
    void whatAPlayerPlayedFromStaysEverKnownWhenAQueueItCannotNameFollows() {
        PlayerParts parts = PlayerParts.EMPTY.merge(loaded(STATION, null)).merge(loaded(QUEUE, null));

        assertThat(parts.mediaSaid()).isFalse();
        assertThat(parts.heard().loadedOnce()).isTrue();
    }
}
