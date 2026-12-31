package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.EnumSet;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A report stands by nothing whose subscription's lease is over, whatever set the report off and before any sweep
 * (ADR-0045). One subscription is granted for less than the others, and the wall clock passes its end.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class LeaseOverAtTheReportTest {

    private static final String SID = "uuid:FAKE-SID-1";

    private LossRig rig;

    @AfterEach
    void stop() {
        if (rig != null) {
            rig.close();
        }
    }

    /** The player's own live event must not have the list, long unheard, say what the queue was filled from. */
    @Test
    void aPlayersOwnEventDoesNotHaveAListWhoseLeaseIsOverSaidAsKnown() {
        lapsed(EventService.CONTENT_DIRECTORY);

        plays();

        assertThat(rig.room().unknown().names()).contains("favourite");
    }

    @Test
    void theGroupingIsNotStoodByOnceItsLeaseIsOver() {
        lapsed(EventService.ZONE_GROUP_TOPOLOGY);

        sounds();

        assertThat(rig.room().unknown().names()).contains("coordinator", "members");
    }

    @Test
    void whatIsPlayedIsNotStoodByOnceItsLeaseIsOver() {
        lapsed(EventService.AV_TRANSPORT);

        sounds();

        assertThat(rig.room().unknown().names()).contains("playback", "track", "source");
    }

    @Test
    void theSoundIsNotStoodByOnceItsLeaseIsOver() {
        lapsed(EventService.RENDERING_CONTROL);

        plays();

        assertThat(rig.room().unknown().names()).contains("volume", "muted");
    }

    /** The lease is all that says so: nothing is counted, and with the clock put back the next report says known. */
    @Test
    void aClockPutBackHasTheNextReportSayItKnownAgainAndNothingWasCounted() {
        lapsed(EventService.RENDERING_CONTROL);
        plays();
        rig.clock.jumpTo(rig.clock.instant().minus(Duration.ofSeconds(700)));

        plays("x-fake:another", 2);

        assertThat(rig.room().unknown().names()).doesNotContain("volume", "muted");
    }

    /**
     * The call that fails leaves no player to be the anchor, and the resync that would count the household's two has
     * not run: the lease last granted to each still says nothing stands by them.
     */
    @Test
    void theGroupingIsNotSaidAsKnownOnceTheOnlyPlayerHasGoneUnderALeaseThatIsOver() {
        lapsed(EventService.ZONE_GROUP_TOPOLOGY);
        rig.speaker.always("GetVolume", new FakeSpeaker.Reset());
        assertThat(rig.link.transport().volume(FakeIds.player(1),
            Deadline.after(rig.clock.ticker(), TestPatience.NETWORK))).isNotInstanceOf(CallResult.Ok.class);
        assertThat(rig.link.transport().status(FakeIds.player(1)).online()).isFalse();

        rig.states.lossesTakenIn();

        assertThat(((HomeState) rig.sink.latest().get(SonosKinds.HOME)).unknown().names()).contains("playersFound");
    }

    /** The same with others left: the next anchor was never granted either, which makes the old lease no less over. */
    @Test
    void theGroupingIsNotSaidAsKnownWhileTheNextAnchorIsStillToSubscribe() {
        try (NobodyLeftRig three = NobodyLeftRig.withEvents()) {
            int anchor = three.numbers.get(0);
            three.clock.jumpTo(three.clock.instant().plus(Duration.ofHours(1)));
            three.says(anchor, action -> three.speaker(anchor).always(action, new FakeSpeaker.Reset()));
            assertThat(three.link.transport().volume(FakeIds.player(anchor),
                Deadline.after(three.clock.ticker(), TestPatience.NETWORK))).isNotInstanceOf(CallResult.Ok.class);
            assertThat(three.link.transport().status(FakeIds.player(anchor)).online()).isFalse();

            three.states.lossesTakenIn();

            assertThat(three.named()).contains("playersFound", "kitchen members", "office coordinator");
        }
    }

    private void lapsed(EventService shorter) {
        rig = new LossRig(Duration.ofSeconds(3),
            speaker -> speaker.always(FakeSpeaker.subscribe(GenaClient.path(shorter)),
                SubHarness.granted(SID, 600)),
            clock -> clock.coupleTicker(new ManualTicker()));
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), SID, "2", 33,
            EnumSet.allOf(EventService.class));
        handled();
        assertThat(rig.room().unknown().names()).doesNotContain("coordinator", "members", "favourite", "playback",
            "volume", "muted");
        rig.clock.jumpTo(rig.clock.instant().plus(Duration.ofSeconds(700)));
    }

    private void plays() {
        plays("x-fake:other", 1);
    }

    private void plays(String source, long seq) {
        String body = LossSpeaker.playingFrom(source);
        assertThat(LossSpeaker.post(rig.speaker, rig.link.eventPort(), EventService.AV_TRANSPORT, SID, seq,
            body.length(), body)).isEqualTo(200);
        handled();
    }

    private void sounds() {
        assertThat(LossSpeaker.sendsVolume(rig.speaker, rig.link.eventPort(), 1, 40)).isEqualTo(200);
        handled();
    }

    private void handled() {
        Eventually.await("the event to be handed over", rig.link::listenerIdle);
        rig.gate.drain();
    }
}
