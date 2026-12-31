package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** When a room's track, art and stream title are stood by (ADR-0045). */
class ProjectionMembersTest {

    private static final PlayerId PLAYER = FakeIds.player(1);
    private static final String STATION = "x-rincon-mp3radio://radio.invalid/one";

    private static List<String> unknown(PlayerParts parts, Set<String> foundLoaded) {
        SentAddresses sent = new SentAddresses(Set::of);
        foundLoaded.forEach(sent::found);
        Catalogue catalogue = new Catalogue(List.of(new Catalogue.RoomEntry(ResourceKey.of("room_1"), "id", PLAYER,
            "Room 1", null, 50, false, false)), List.of(), List.of(), List.of());
        StateProjector.View view = new StateProjector.View(catalogue, Topologies.of(1, 1), Map.of(PLAYER, parts),
            Map.of(), sent, true, false, uri -> 0);
        PlayerStatus usable = new PlayerStatus(true, false);
        return StateProjector.room(catalogue.rooms().getFirst(), view, usable, usable,
            StateProjector.Lookups.with(new ArtIds(new byte[32]))).unknown().names();
    }

    private static PlayerParts parts(SourceKind source, String uri, Track track, ArtRef trackArt, boolean trackSaid,
            boolean metadataSaid) {
        return new PlayerParts(null, uri, source, track, null, null, null, trackArt, null, null, trackSaid,
            metadataSaid, PlayerParts.EMPTY.heard());
    }

    private static Stream<Arguments> tracks() {
        Track song = new Track("Invented Song", null, null);
        return Stream.of(
            // track said, address, track is stood by
            Arguments.of(true, STATION, song, true),
            Arguments.of(true, STATION, null, true),
            Arguments.of(false, STATION, song, false),
            Arguments.of(true, null, song, false));
    }

    @ParameterizedTest
    @MethodSource("tracks")
    void theTrackIsStoodByOnceItAndWhatIsLoadedHaveBeenSaid(boolean said, String uri, Track track, boolean known) {
        List<String> unknown = unknown(parts(SourceKind.RADIO, uri, track, null, said, false), Set.of());

        assertThat(unknown.contains("track")).isEqualTo(!known);
    }

    private static Stream<Arguments> art() {
        ArtRef speakers = new ArtRef("/getaa?s=1");
        ArtRef refused = new ArtRef("file:///art.png");
        return Stream.of(
            // track said, metadata said, the track's art, art is stood by
            Arguments.of(false, false, null, false),
            Arguments.of(false, true, null, false),
            Arguments.of(true, false, null, false),
            Arguments.of(true, true, null, true),
            Arguments.of(true, false, refused, true),
            Arguments.of(false, false, speakers, true));
    }

    @ParameterizedTest
    @MethodSource("art")
    void artIsStoodByOnceThereIsSomeOrWhereItWouldComeFromHasBeenSaid(boolean trackSaid, boolean metadataSaid,
            ArtRef trackArt, boolean known) {
        List<String> unknown = unknown(parts(SourceKind.RADIO, STATION, null, trackArt, trackSaid, metadataSaid),
            Set.of());

        assertThat(unknown.contains("art")).isEqualTo(!known);
    }

    /** A room that leads and says it follows another has nothing loaded stood by, so it is left out here. */
    @ParameterizedTest
    @EnumSource(value = SourceKind.class, mode = EnumSource.Mode.EXCLUDE, names = "MEMBER")
    void onlyAStreamOrStationFoundAlreadyLoadedHasATitleThatIsNotKnown(SourceKind source) {
        PlayerParts loaded = parts(source, STATION, null, null, false, false);
        boolean streamed = source == SourceKind.STREAM || source == SourceKind.RADIO;

        assertThat(unknown(loaded, Set.of(MediaUris.key(STATION))).contains("streamTitle")).isEqualTo(streamed);
        assertThat(unknown(loaded, Set.of()).contains("streamTitle")).isFalse();
    }
}
