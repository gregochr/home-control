package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The small parts the relay's decisions rest on. */
class RelayPartsTest {

    @Test
    void aReloadWindowStopsTheWatchOnlyWhileItIsOpen() {
        AtomicLong nanos = new AtomicLong();
        ReloadWindows windows = new ReloadWindows(nanos::get);
        List<String> rooms = List.of("a", "b");
        assertThat(windows.stopping("a")).isFalse();

        windows.begin(rooms);
        windows.playing("a");
        assertThat(windows.stopping("a")).isTrue();
        windows.sent(rooms);
        windows.sent(List.of("unknown"));
        windows.playing("a");

        assertThat(windows.stopping("a")).isFalse();
        assertThat(windows.stopping("b")).isTrue();
        nanos.addAndGet(ReloadWindows.LONGEST.toNanos());
        assertThat(windows.stopping("b")).isFalse();
    }

    @Test
    void aPlayingReportWithNoStopBeforeItLeavesTheWindowOpenForTheLateStop() {
        AtomicLong nanos = new AtomicLong();
        ReloadWindows windows = new ReloadWindows(nanos::get);
        List<String> rooms = List.of("a");
        windows.begin(rooms);
        windows.sent(rooms);

        // The report of what played before the reload.
        windows.playing("a");

        assertThat(windows.stopping("a")).isTrue();
        windows.playing("a");
        assertThat(windows.stopping("a")).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"x-rincon-queue:1", "aac://" + "ftp://stream.example.com/one"})
    void aTrackThatNamesNoWebAddressGivesNone(String uri) {
        assertThat(TrackAddress.of(uri)).isEmpty();
    }

    @Test
    void aWrappedOrPlainTrackAddressIsRead() {
        assertThat(TrackAddress.of("aac://" + "HTTPS://stream.example.com/A")).hasValueSatisfying(
            address -> assertThat(address.url()).isEqualTo("https://stream.example.com/A"));
        assertThat(TrackAddress.of("http://stream.example.com/b")).isPresent();
    }

    @Test
    void aPlayerThatIsInNoGroupIsNeverUnchanged() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CommandCounts counts = new CommandCounts(rig.sonos);

            assertThat(counts.unchanged(FakeIds.player(9)).getAsBoolean()).isFalse();
            assertThat(counts.unchangedSincePlay(FakeIds.player(9)).getAsBoolean()).isFalse();
            assertThat(counts.uncommanded(FakeIds.player(1))).isTrue();
        }
    }

    @Test
    void sinceThePlayMeansAPauseAcceptedDuringItCounts() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CommandCounts counts = new CommandCounts(rig.sonos);
            counts.acceptedPlay(FakeIds.player(1), Set.of(FakeIds.player(1)));
            var unchanged = counts.unchangedSincePlay(FakeIds.player(1));
            assertThat(unchanged.getAsBoolean()).isTrue();

            counts.accepted(Set.of(FakeIds.player(2)));

            assertThat(unchanged.getAsBoolean()).isFalse();
            assertThat(counts.unchangedSincePlay(FakeIds.player(1)).getAsBoolean()).isFalse();
            assertThat(counts.unchanged(FakeIds.player(1)).getAsBoolean()).isTrue();
        }
    }

    @Test
    void aRegroupEndsEveryEarlierAnswer() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            CommandCounts counts = new CommandCounts(rig.sonos);
            var unchanged = counts.unchanged(FakeIds.player(1));

            rig.sonos.publish(Topologies.grouped(1, 1, 2));

            assertThat(unchanged.getAsBoolean()).isFalse();
        }
    }

    @Test
    void aRampCoversTheGroupOfTheRoomItIsOnAndNoOther() throws Exception {
        try (SonosRig rig = SonosRig.rampingApart(2, 1, 2)) {
            rig.sonos.volumeOf(2, 40);
            rig.sonos.report(2, Bodies.volume(40));
            String key = rig.room(2).path().substring("rooms/".length());
            rig.commands.ramp(key, Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":40,"to":20,"durationMs":5000}"""), "test");
            Eventually.await("the ramp", () -> rig.queues.ledger().ramp(rig.room(2)).isPresent());

            assertThat(RampCover.covers(rig.states.catalogue(), List.of(FakeIds.player(2)),
                room -> RampCommands.ramp(rig.queues, room), room -> false)).isTrue();
            assertThat(RampCover.covers(rig.states.catalogue(), List.of(FakeIds.player(1)),
                room -> RampCommands.ramp(rig.queues, room), room -> false)).isFalse();
        }
    }

    @Test
    void aRampThatTracksOneOfThePlayersCoversItThoughItIsOnAnotherRoom() throws Exception {
        try (SonosRig rig = SonosRig.rampingApart(2, 1, 2)) {
            rig.sonos.volumeOf(2, 40);
            rig.sonos.report(2, Bodies.volume(40));
            String key = rig.room(2).path().substring("rooms/".length());
            rig.commands.ramp(key, Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":40,"to":20,"durationMs":5000}"""), "test");
            Eventually.await("the ramp", () -> rig.queues.ledger().ramp(rig.room(2)).isPresent());
            var view = RampCommands.ramp(rig.queues, rig.room(2));

            assertThat(RampCover.covers(rig.states.catalogue(), List.of(FakeIds.player(2)),
                room -> room.equals(rig.room(1)) ? view : java.util.Optional.empty(), room -> false)).isTrue();
        }
    }

    @Test
    void aReloadSpecSaysWhereItGoesAndNothingOfItsAddresses() {
        ReloadSpec.Target target = new ReloadSpec.Target("0123456789abcdef", "radio_one", "x-sonosapi-stream:s1",
            null);
        ReloadSpec spec = new ReloadSpec(FakeIds.player(1), target, ReloadSpec.Move.toRelay(
            "x-rincon-mp3radio://192.0.2.1:8791/radio/x", Set.of(TransportState.PLAYING)), () -> true,
            new ReloadWindows(() -> 0L), RelayHook.NONE, result -> { });

        assertThat(spec.name()).isEqualTo("reload");
        assertThat(spec.settlesOnApply()).isTrue();
        assertThat(spec.toString()).isEqualTo(
            "ReloadSpec[favourite=Target[alias=radio_one], Move[toRelay=true, from=[PLAYING], playIn=[PLAYING]]]");
    }
}
