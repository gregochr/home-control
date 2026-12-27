package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.gregochr.home.platform.core.command.AimHistory;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a room's report means to a running ramp: any stop cancels, a volume from outside rebases (STEP-9 2.4). */
class SonosRampWatchTest {

    private static final long NOW = 1_000L;
    private static final long LIFE = 60L;
    private static final String PLAYING = TransportState.PLAYING.name();

    private SonosRig rig;
    private final RampStops stops = new RampStops();
    private SonosRampWatch watch;
    private Catalogue.RoomEntry lounge;
    private Catalogue.RoomEntry kitchen;
    private RampView ramp;

    @BeforeEach
    void start() {
        rig = SonosRig.grouped(1, 2);
        watch = new SonosRampWatch(rig.states, () -> NOW, LIFE, stops);
        lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow();
        kitchen = rig.states.catalogue().roomOf(FakeIds.player(2)).orElseThrow();
        ramp = mock(RampView.class);
        when(ramp.resource()).thenReturn(lounge.resource());
        when(ramp.id()).thenReturn(new CommandId(UUID.randomUUID()));
        when(ramp.watching()).thenReturn(aims(40.0, 38.0));
    }

    /** What the watch has seen of a ramp whose last two aims were these. */
    private static RampView.Watching aims(double prev, double last) {
        return new RampView.Watching(RampView.Phase.RUNNING, true, false, false, prev, prev, last,
            new AimHistory(List.of(), List.of(), false), prev);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    /** A report is judged by what the watch has seen of the ramp, so each case of a test starts on a new one. */
    private void anotherRamp() {
        when(ramp.id()).thenReturn(new CommandId(UUID.randomUUID()));
    }

    private RoomState state(Catalogue.RoomEntry room, String playback, Integer volume, String mediaKey) {
        return new RoomState(room.id(), true, false, "lounge", List.of("lounge", "kitchen"), playback, volume, false,
            false, null, null, null, null, null, null, mediaKey);
    }

    @Test
    void aChangeFromPlayingToASettledStateCancelsPaused() {
        for (TransportState to : List.of(TransportState.PAUSED, TransportState.STOPPED, TransportState.NO_MEDIA)) {
            assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, to.name(), 38, "a"), ramp))
                .as(to.name()).isEqualTo(new WatchResult.Cancel(CancelReason.PAUSED));
        }
    }

    @Test
    void aTransitionBetweenTwoTracksOfAQueueKeepsTheRamp() {
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "queue"), state(lounge, "TRANSITIONING", 38, "queue"),
            ramp)).isNotInstanceOf(WatchResult.Cancel.class);
        assertThat(watch.onReport(state(lounge, "TRANSITIONING", 38, "queue"), state(lounge, PLAYING, 38, "queue"),
            ramp)).isNotInstanceOf(WatchResult.Cancel.class);
    }

    @Test
    void aTransitionThatSettlesInAStopCancelsPausedHoweverManyReportsCameBetween() {
        watch.onReport(state(lounge, PLAYING, 38, "queue"), state(lounge, "TRANSITIONING", 38, "queue"), ramp);
        watch.onReport(state(lounge, "TRANSITIONING", 38, "queue"), state(lounge, "TRANSITIONING", 38, "queue"), ramp);

        assertThat(watch.onReport(state(lounge, "TRANSITIONING", 38, "queue"), state(lounge, "STOPPED", 38, "queue"),
            ramp)).isEqualTo(new WatchResult.Cancel(CancelReason.PAUSED));
    }

    @Test
    void aStopTheWatchNeverSawAPlayBeforeDoesNotCancelButOneAfterALaterPlayDoes() {
        watch.onReport(state(lounge, "TRANSITIONING", 38, "a"), state(lounge, "STOPPED", 38, "a"), ramp);
        watch.onReport(state(lounge, "STOPPED", 38, "a"), state(lounge, PLAYING, 38, "a"), ramp);

        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, "PAUSED", 38, "a"), ramp))
            .isEqualTo(new WatchResult.Cancel(CancelReason.PAUSED));
    }

    @Test
    void theNextTrackOfTheSameSourceKeepsTheRampAndANewSourceAfterATransitionCancels() {
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "queue"), state(lounge, PLAYING, 38, "queue"), ramp))
            .as("the key is the source's, and a next track leaves it as it was")
            .isNotInstanceOf(WatchResult.Cancel.class);
        watch.onReport(state(lounge, PLAYING, 38, "queue"), state(lounge, "TRANSITIONING", 38, "other"), ramp);

        assertThat(watch.onReport(state(lounge, "TRANSITIONING", 38, "other"), state(lounge, PLAYING, 38, "other"),
            ramp)).isEqualTo(new WatchResult.Cancel(CancelReason.PAUSED));
    }

    @Test
    void aStateAloneNeverCancels() {
        anotherRamp();
        assertThat(watch.onReport(state(lounge, "TRANSITIONING", 38, "a"), state(lounge, "STOPPED", 38, "a"), ramp))
            .isNotInstanceOf(WatchResult.Cancel.class);
        anotherRamp();
        assertThat(watch.onReport(state(lounge, "STOPPED", 38, "a"), state(lounge, PLAYING, 38, "a"), ramp))
            .isNotInstanceOf(WatchResult.Cancel.class);
        anotherRamp();
        assertThat(watch.onReport(state(lounge, "PAUSED", 38, "a"), state(lounge, "PAUSED", 38, "a"), ramp))
            .isNotInstanceOf(WatchResult.Cancel.class);
        anotherRamp();
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, null, 38, "a"), ramp))
            .as("a report that does not carry the playback says nothing about it")
            .isNotInstanceOf(WatchResult.Cancel.class);
    }

    @Test
    void aNewStreamWhilePlayingCancelsAndTheSameStreamDoesNot() {
        anotherRamp();
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, 38, "b"), ramp))
            .isEqualTo(new WatchResult.Cancel(CancelReason.PAUSED));
        anotherRamp();
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, 38, "a"), ramp))
            .isNotInstanceOf(WatchResult.Cancel.class);
        anotherRamp();
        assertThat(watch.onReport(state(lounge, PLAYING, 38, null), state(lounge, PLAYING, 38, "b"), ramp))
            .as("no earlier stream to compare with").isNotInstanceOf(WatchResult.Cancel.class);
        anotherRamp();
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, 38, null), ramp))
            .as("no later stream to compare with").isNotInstanceOf(WatchResult.Cancel.class);
    }

    @Test
    void aVolumeInsideWhatTheRampIsWritingIsObservedAndOutsideItIsARebase() {
        assertThat(watch.onReport(state(lounge, PLAYING, 40, "a"), state(lounge, PLAYING, 39, "a"), ramp))
            .isEqualTo(WatchResult.OBSERVED);
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, 38, "a"), ramp))
            .isEqualTo(WatchResult.OBSERVED);
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, 55, "a"), ramp))
            .isEqualTo(new WatchResult.Rebase(55));
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, 12, "a"), ramp))
            .isEqualTo(new WatchResult.Rebase(12));
    }

    @Test
    void theBandIsCappedAtTheRoomsOwnMaximum() {
        when(ramp.watching()).thenReturn(aims(90.0, 88.0));
        int cap = lounge.volumeCap();

        assertThat(watch.onReport(state(lounge, PLAYING, cap, "a"), state(lounge, PLAYING, cap, "a"), ramp))
            .isEqualTo(WatchResult.OBSERVED);
        assertThat(watch.onReport(state(lounge, PLAYING, cap, "a"), state(lounge, PLAYING, cap + 1, "a"), ramp))
            .as("a volume above the cap is not what the ramp writes").isEqualTo(new WatchResult.Rebase(cap + 1));
    }

    @Test
    void aMemberWithALiveMarkIsNeverRebasedByAReportButOneWithoutIsRebased() {
        when(ramp.liveMark(kitchen.resource(), NOW, LIFE)).thenReturn(true);

        assertThat(watch.onReport(state(kitchen, PLAYING, 38, "a"), state(kitchen, PLAYING, 70, "a"), ramp))
            .isEqualTo(WatchResult.NONE);

        when(ramp.liveMark(kitchen.resource(), NOW, LIFE)).thenReturn(false);

        assertThat(watch.onReport(state(kitchen, PLAYING, 38, "a"), state(kitchen, PLAYING, 70, "a"), ramp))
            .isEqualTo(new WatchResult.Rebase(70));
    }

    @Test
    void theRampsOwnRoomIsRebasedEvenWhileAMarkOfItsOwnIsLive() {
        when(ramp.liveMark(lounge.resource(), NOW, LIFE)).thenReturn(true);

        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, 70, "a"), ramp))
            .as("the platform gates the room's own nudge by its mark; the watch judges the level")
            .isEqualTo(new WatchResult.Rebase(70));
    }

    @Test
    void nothingIsJudgedForAFixedOutputAnUnknownVolumeAnAsleepRoomOrAnotherKindOfState() {
        RoomState fixed = new RoomState(lounge.id(), true, false, "lounge", List.of("lounge"), PLAYING, 99, false,
            true, null, null, null, null, null, null, "a");

        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), fixed, ramp)).isEqualTo(WatchResult.NONE);
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, null, "a"), ramp))
            .isEqualTo(WatchResult.NONE);
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), RoomState.asleep(lounge.id()), ramp))
            .isEqualTo(WatchResult.NONE);
        assertThat(watch.onReport(null, state(lounge, PLAYING, 70, "a"), ramp)).isEqualTo(WatchResult.NONE);
        assertThat(watch.onReport("x", "y", ramp)).isEqualTo(WatchResult.NONE);
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), "y", ramp)).isEqualTo(WatchResult.NONE);
        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"),
            new RoomState("not-a-room", true, false, null, List.of(), PLAYING, 70, false, false, null, null, null,
                null, null, null, null), ramp)).isEqualTo(WatchResult.NONE);
    }

    @Test
    void aRoomThatSettlesStoppedWhileItsRampIsBeingPausedIsNoted() {
        for (String settled : List.of("PAUSED", "STOPPED", "NO_MEDIA")) {
            anotherRamp();

            watch.onPausing(state(lounge, settled, 38, "a"), ramp);

            assertThat(stops.seen(ramp.id())).as(settled).isTrue();
        }
    }

    @Test
    void aRoomThatPlaysOrSaysNothingOfItsPlaybackWhileItsRampIsBeingPausedIsNotNoted() {
        watch.onPausing(state(lounge, PLAYING, 38, "a"), ramp);
        watch.onPausing(state(lounge, "TRANSITIONING", 38, "a"), ramp);
        watch.onPausing(state(lounge, null, 38, "a"), ramp);
        watch.onPausing("not a room state", ramp);

        assertThat(stops.seen(ramp.id())).isFalse();
    }

    @Test
    void aWatchThatHasSeenMoreRoomsThanItRemembersCarriesOn() {
        for (int n = 0; n < 300; n++) {
            anotherRamp();
            assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, PLAYING, 38, "a"), ramp))
                .isNotInstanceOf(WatchResult.Cancel.class);
        }
        anotherRamp();

        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, "STOPPED", 38, "a"), ramp))
            .isEqualTo(new WatchResult.Cancel(CancelReason.PAUSED));
    }

    /** A watch told of a reload of the lounge that is under way. */
    private ReloadWindows reloadingTheLounge() {
        ReloadWindows windows = new ReloadWindows(rig.time.ticker());
        watch = new SonosRampWatch(rig.states, () -> NOW, LIFE, stops, windows);
        windows.begin(List.of(lounge.id()));
        return windows;
    }

    @Test
    void theStopOfAReloadUnderWayIsNotNotedWhileARampIsBeingPaused() {
        reloadingTheLounge();

        watch.onPausing(state(lounge, "STOPPED", 38, "a"), ramp);

        assertThat(stops.seen(ramp.id())).isFalse();
    }

    @Test
    void aPauseDuringAReloadIsSomeonesOwnAndCancels() {
        reloadingTheLounge();

        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, "PAUSED", 38, "a"), ramp))
            .isEqualTo(new WatchResult.Cancel(CancelReason.PAUSED));
    }

    @Test
    void oncePlayingAgainAfterAReloadTheNextStopCancels() {
        ReloadWindows windows = reloadingTheLounge();
        windows.sent(List.of(lounge.id()));
        watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, "STOPPED", 38, "a"), ramp);

        watch.onReport(state(lounge, "STOPPED", 38, "a"), state(lounge, PLAYING, 38, "a"), ramp);

        assertThat(watch.onReport(state(lounge, PLAYING, 38, "a"), state(lounge, "STOPPED", 38, "a"), ramp))
            .isEqualTo(new WatchResult.Cancel(CancelReason.PAUSED));
    }
}
