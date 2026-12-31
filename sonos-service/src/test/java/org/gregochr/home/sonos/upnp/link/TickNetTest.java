package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The net at each tick (ADR-0045): what is still lost though a read could restore it now, and has nothing waiting, is
 * asked for once; and nothing else is.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class TickNetTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final Duration PAST_A_TICK = Duration.ofSeconds(61);

    /** The requests each of these gets without the net, counted on the commit before it: the net adds none. */
    private static final long WHEN_HEALTHY = 74;
    private static final long WHEN_REFUSED = 103;
    private static final long WHEN_SILENT = 68;
    private static final long READS_WHEN_FAILING = 46;

    private LossRig rig;

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void aGroupingWhoseOneAskFoundTheLeaseEndedIsKnownAtTheTickAfterTheClockIsPutBack() {
        heard();
        askedUnderALapse(() -> rig.link.transport().readTopology(FakeIds.player(1),
            Deadline.after(rig.clock.ticker(), TestPatience.NETWORK)));
        assertThat(rig.home().unknown().names()).contains("playersFound");

        putTheClockBackPastATick();

        assertThat(rig.home().unknown().names()).doesNotContain("playersFound");
        assertThat(rig.room().unknown().names()).doesNotContain("coordinator", "members");
    }

    @Test
    void aVolumeWhoseOneAskFoundTheLeaseEndedIsKnownAtTheTickAfterTheClockIsPutBack() {
        heard();
        askedUnderALapse(() -> {
            assertThat(LossSpeaker.sendsVolume(rig.speaker, rig.link.eventPort(), 1, 40)).isEqualTo(200);
            Eventually.await("the event to be handed over", rig.link::listenerIdle);
        });
        assertThat(rig.room().unknown().names()).contains("volume");

        putTheClockBackPastATick();

        assertThat(rig.room().unknown().names()).doesNotContain("volume", "muted");
    }

    @Test
    void aListWhoseOneAskFoundTheLeaseEndedIsKnownAtTheTickAfterTheClockIsPutBack() {
        heard();
        askedUnderALapse(() -> rig.favourites.request());
        assertThat(rig.home().unknown().names()).contains("unresolved");

        putTheClockBackPastATick();

        assertThat(rig.home().unknown().names()).doesNotContain("unresolved");
        assertThat(rig.room().unknown().names()).doesNotContain("favourite");
    }

    @Test
    void aHealthyHomeIsAskedNothingMoreByTheNet() {
        heard();

        assertThat(callsOver(Duration.ofMinutes(10), "")).isEqualTo(WHEN_HEALTHY);
    }

    @Test
    void aSpeakerThatRefusesEverySubscriptionIsAskedNothingMoreByTheNet() {
        rig = coupled(speaker -> LossSpeaker.subscriptions(speaker, new FakeSpeaker.Answer(500, "", Map.of())));
        rig.gate.drain();

        assertThat(callsOver(Duration.ofMinutes(10), "")).isEqualTo(WHEN_REFUSED);
    }

    @Test
    void aSilentSubscriptionIsAskedNothingMoreByTheNet() {
        rig = coupled(speaker -> { });
        rig.advance(Duration.ofSeconds(15));
        assertThat(rig.home().eventsSilent()).isTrue();

        assertThat(callsOver(Duration.ofMinutes(10), "")).isEqualTo(WHEN_SILENT);
    }

    /** Only a full read of the sound asks this, so its count is the reads: the net adds none to the back-off's. */
    @Test
    void aSpeakerWhoseReadsFailIsReadNoOftenerThanTheBackOffAsks() {
        heard();
        rig.speaker.always("GetOutputFixed", new FakeSpeaker.Answer(500, ""));
        assertThat(LossSpeaker.sendsVolume(rig.speaker, rig.link.eventPort(), 5, 40)).isEqualTo(200);
        Eventually.await("the event to be handed over", rig.link::listenerIdle);

        assertThat(callsOver(Duration.ofMinutes(20), "GetOutputFixed")).isEqualTo(READS_WHEN_FAILING);
    }

    private void heard() {
        rig = coupled(speaker -> { });
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), SID, "2", 33,
            EnumSet.allOf(EventService.class));
        Eventually.await("the first events to be handed over", rig.link::listenerIdle);
        rig.gate.drain();
        assertThat(rig.home().unknown().names()).doesNotContain("playersFound", "unresolved");
    }

    private static LossRig coupled(Consumer<FakeSpeaker> script) {
        return new LossRig(Duration.ofSeconds(3), script, clock -> clock.coupleTicker(new ManualTicker()));
    }

    /** The wall clock passes every lease, something counts a loss, and its one ask runs while it still has. */
    private void askedUnderALapse(Runnable counts) {
        rig.clock.jumpTo(rig.clock.instant().plus(Duration.ofHours(1)));
        counts.run();
        rig.advance(Duration.ofSeconds(2));
    }

    private void putTheClockBackPastATick() {
        rig.clock.jumpTo(rig.clock.instant().minus(Duration.ofHours(1)));
        rig.advance(PAST_A_TICK);
    }

    private long callsOver(Duration time, String action) {
        long before = requests(action);
        rig.advance(time);
        return requests(action) - before;
    }

    private long requests(String action) {
        return rig.speaker.requests().stream()
            .filter(request -> action.isEmpty()
                || request.soapAction() != null && request.soapAction().endsWith("#" + action + "\""))
            .count();
    }
}
