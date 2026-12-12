package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.naming.DeviceIds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DeviceRecordsTest {

    private static final InetSocketAddress ADDRESS = new InetSocketAddress(InetAddress.getLoopbackAddress(), 1400);

    @Test
    void aPlayerIdPrintsNothingAndHashesToSixteenHexCharacters() {
        PlayerId id = FakeIds.player(1);

        assertThat(id.toString()).isEqualTo("PlayerId[redacted]");
        assertThat(id.hashed()).isEqualTo(DeviceIds.of("sonos:", FakeIds.PLAYER_1)).hasSize(16);
        assertThat(id.hashed()).isNotEqualTo(FakeIds.player(2).hashed());
    }

    @Test
    void aPlayerIdMustBeARinconId() {
        assertThatThrownBy(() -> new PlayerId("not-a-player")).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Not a player id");
        assertThatThrownBy(() -> new PlayerId(null)).isInstanceOf(NullPointerException.class);
        assertThat(PlayerId.parse(FakeIds.PLAYER_3)).contains(FakeIds.player(3));
        assertThat(PlayerId.parse("nope")).isEmpty();
        assertThat(PlayerId.parse(null)).isEmpty();
        assertThat(PlayerId.parse("RINCON_")).isEmpty();
    }

    @Test
    void aPlayerPrintsItsRoomAndNeverItsAddressOrId() {
        Player player = new Player(FakeIds.player(1), "Lounge", ADDRESS, 7);

        assertThat(player.toString()).isEqualTo("Player[roomName=Lounge, bootSeq=7]");
        assertThatThrownBy(() -> new Player(null, "Lounge", ADDRESS, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Player(FakeIds.player(1), null, ADDRESS, 1))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Player(FakeIds.player(1), "Lounge", null, 1))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void aTopologyCopiesItsListsAndFindsPlayersAndGroups() {
        Player lounge = new Player(FakeIds.player(1), "Lounge", ADDRESS, 1);
        List<Player> players = new ArrayList<>(List.of(lounge));
        Group group = new Group(FakeIds.player(1), List.of(FakeIds.player(1)));
        Topology topology = new Topology(players, List.of(group), List.of(), List.of());

        players.clear();

        assertThat(topology.players()).containsExactly(lounge);
        assertThat(topology.player(FakeIds.player(1))).contains(lounge);
        assertThat(topology.player(FakeIds.player(2))).isEmpty();
        assertThat(topology.groupOf(FakeIds.player(1))).contains(group);
        assertThat(topology.groupOf(FakeIds.player(2))).isEmpty();
        assertThat(topology.coordinatorOf(FakeIds.player(1))).contains(FakeIds.player(1));
        assertThat(topology.coordinatorOf(FakeIds.player(2))).isEmpty();
    }

    @Test
    void aGroupCopiesItsMembers() {
        List<PlayerId> members = new ArrayList<>(List.of(FakeIds.player(1)));
        Group group = new Group(null, members);

        members.clear();

        assertThat(group.members()).containsExactly(FakeIds.player(1));
        assertThat(group.coordinator()).isNull();
    }

    @Test
    void nonRoomsAndVanishedDevicesRejectMissingParts() {
        assertThatThrownBy(() -> new NonRoom(null, NonRoom.Kind.BRIDGE)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new NonRoom(FakeIds.player(1), null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new VanishedDevice(null, "x")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new VanishedDevice(FakeIds.player(1), null))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void onlyTheReasonSleepingIsSleeping() {
        assertThat(new VanishedDevice(FakeIds.player(1), "sleeping").sleeping()).isTrue();
        assertThat(new VanishedDevice(FakeIds.player(1), "powered off").sleeping()).isFalse();
    }

    @Test
    void aShortcutFavouriteIsNeverPlayable() {
        Favourite shortcut = new Favourite("FV:2/1", "Favourite 1", FavouriteType.SHORTCUT, null, null, null);
        Favourite instant = new Favourite("FV:2/2", "Favourite 2", FavouriteType.INSTANT_PLAY,
            "x-rincon-mp3radio://stream.example.com/a", null, null);

        assertThat(shortcut.playable()).isFalse();
        assertThat(shortcut.unplayableReason()).contains("no-playable-uri");
        assertThat(instant.playable()).isTrue();
        assertThat(instant.unplayableReason()).isEmpty();
    }

    @Test
    void aFavouritePrintsOnlyWhetherItHasAUriAndMetadata() {
        assertThat(new Favourite("i", "t", FavouriteType.INSTANT_PLAY, "u", "m", null).toString())
            .isEqualTo("Favourite[type=INSTANT_PLAY, hasUri=true, hasMetadata=true]");
        assertThat(new Favourite("i", "t", FavouriteType.SHORTCUT, null, "m", null).toString())
            .isEqualTo("Favourite[type=SHORTCUT, hasUri=false, hasMetadata=true]");
        assertThat(new Favourite("i", "t", FavouriteType.SHORTCUT, "u", null, null).toString())
            .isEqualTo("Favourite[type=SHORTCUT, hasUri=true, hasMetadata=false]");
    }

    @Test
    void aFavouriteWithMetadataButNoClassIsUnplayableAndOneWithBothIsPlayable() {
        String uri = "aac://stream.example.com/a";
        Favourite unreadable = new Favourite("i", "t", FavouriteType.INSTANT_PLAY, uri, "m", null);
        Favourite readable = new Favourite("i", "t", FavouriteType.INSTANT_PLAY, uri, "m", "c");
        Favourite bare = new Favourite("i", "t", FavouriteType.INSTANT_PLAY, uri, null, null);

        assertThat(unreadable.unplayableReason()).contains("unreadable-metadata");
        assertThat(unreadable.playable()).isFalse();
        assertThat(readable.playable()).isTrue();
        assertThat(bare.playable()).isTrue();
    }

    @Test
    void aTrackStateIsAbsentClearedOrPresent() {
        Track track = new Track("t", null, null);

        assertThat(TrackState.ABSENT).isEqualTo(new TrackState.Absent()).isNotEqualTo(TrackState.CLEARED);
        assertThat(new TrackState.Present(track).track()).isEqualTo(track);
        assertThatThrownBy(() -> new TrackState.Present(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PlayerReport(null, null, null, null, null, null, null, null, null, null))
            .isInstanceOf(NullPointerException.class);
        assertThat(new PlayerReport(null, null, null, null, null, null, TrackState.CLEARED, null, null, null)
            .toString()).endsWith("track=Cleared]");
    }

    @Test
    void aFavouriteRejectsMissingParts() {
        assertThatThrownBy(() -> new Favourite(null, "t", FavouriteType.INSTANT_PLAY, null, null, null))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Favourite("i", null, FavouriteType.INSTANT_PLAY, null, null, null))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Favourite("i", "t", null, null, null, null))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void aStreamTargetRejectsMissingPartsAndHidesItsUri() {
        assertThatThrownBy(() -> new StreamTarget(null, "t")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new StreamTarget("u", null)).isInstanceOf(NullPointerException.class);
        assertThat(new StreamTarget("x-rincon-mp3radio://stream.example.com/live", "Favourite 1").toString())
            .isEqualTo("StreamTarget[title=Favourite 1]");
    }

    @Test
    void anEmptyReportHoldsNothing() {
        PlayerReport empty = PlayerReport.empty();

        assertThat(empty.transport()).isNull();
        assertThat(empty.volume()).isNull();
        assertThat(empty.toString()).isEqualTo(
            "PlayerReport[transport=null, source=null, volume=null, muted=null, fixedVolume=null, track=Absent]");
    }

    @ParameterizedTest
    @EnumSource(Step.class)
    void aStepsLabelIsLowerCaseWithHyphens(Step step) {
        assertThat(step.label()).isEqualTo(step.name().toLowerCase(java.util.Locale.ROOT).replace("_", "-"));
        assertThat(step.label()).doesNotContain("_").isLowerCase();
    }

    @Test
    void someStepLabelsAreExactlyWhatProblemsShow() {
        assertThat(Step.SET_VOLUME.label()).isEqualTo("set-volume");
        assertThat(Step.READ_TOPOLOGY.label()).isEqualTo("read-topology");
        assertThat(Step.PLAY.label()).isEqualTo("play");
    }
}
