package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.EnumSet;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.device.EventService;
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
        rig.close();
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
