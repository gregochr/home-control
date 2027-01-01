package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.ResourceId;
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

    /** The browse fails under no live subscription: nothing retries it, so the loss has to be counted. */
    @Test
    void aListWhoseBrowseFailedAsTheLeaseEndedIsKnownAtTheTickAfterTheClockIsPutBack() throws InterruptedException {
        heard();
        CountDownLatch answer = new CountDownLatch(1);
        rig.speaker.once("Browse", new FakeSpeaker.Held(answer, new FakeSpeaker.Answer(500, "")));
        long asked = requests("Browse");
        Thread browse = Thread.ofPlatform().start(rig.favourites::request);
        Eventually.await("the browse to reach the speaker", () -> requests("Browse") > asked);
        rig.clock.jumpTo(rig.clock.instant().plus(Duration.ofHours(1)));
        answer.countDown();
        browse.join(TestPatience.NETWORK);
        assertThat(browse.isAlive()).isFalse();
        rig.advance(Duration.ofSeconds(2));
        assertThat(rig.home().unknown().names()).contains("unresolved");

        putTheClockBackPastATick();

        assertThat(rig.home().unknown().names()).doesNotContain("unresolved");
        assertThat(rig.room().unknown().names()).doesNotContain("favourite");
    }

    /** What the tick has reported again is what was reported before, which the platform does not publish. */
    @Test
    void aHealthyHomesTicksReportNothingThatHasChanged() {
        heardAndAnsweredAlike();
        // past the first polls, which bring what only a read says
        rig.advance(Duration.ofMinutes(16));
        Map<ResourceId, Object> before = rig.sink.latest();
        int reports = rig.sink.reports().size();
        int occurrences = rig.sink.occurrences().size();

        rig.advance(Duration.ofMinutes(10));

        assertThat(rig.sink.reports()).hasSizeGreaterThan(reports);
        assertThat(rig.sink.reports().subList(reports, rig.sink.reports().size()))
            .allSatisfy(report -> assertThat(report.state()).isEqualTo(before.get(report.resource())));
        assertThat(rig.sink.occurrences()).hasSize(occurrences);
    }

    /** A report made while a lease was over says unknown; only the tick reports again once the clock is put back. */
    @Test
    void whatWasSaidUnknownForALeaseAloneIsKnownAtTheTickAfterTheClockIsPutBack() {
        heardAndAnsweredAlike();
        rig.clock.jumpTo(rig.clock.instant().plus(Duration.ofHours(1)));
        rig.states.lossesTakenIn();
        assertThat(rig.home().unknown().names()).contains("playersFound");
        rig.clock.jumpTo(rig.clock.instant().minus(Duration.ofHours(1)));

        rig.advance(PAST_A_TICK);

        assertThat(rig.home().unknown().names()).doesNotContain("playersFound");
        assertThat(rig.room().unknown().names()).doesNotContain("coordinator", "members", "volume", "playback");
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

    /** Healthy as a real home is: every read says what the events said, so no check finds a thing to read again. */
    private void heardAndAnsweredAlike() {
        heard();
        LossSpeaker.answers(rig.speaker, "2", 33);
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

    /** A read that is on its way is not asked for again: the tick would have the speaker read a second time. */
    @Test
    void aSourceWhoseReadIsStillOnItsWayAtATickIsReadOnce() {
        heardAndAnsweredAlike();
        long before = requests("GetOutputFixed");
        assertThat(LossSpeaker.sendsUnreadable(rig.speaker, rig.link.eventPort(), 1)).isEqualTo(200);
        Eventually.await("the event to be handed over", rig.link::listenerIdle);
        // of what applying the event sets going, the first tells the listeners and the second is the read
        rig.gate.holdAfter(1);
        rig.gate.drain();
        rig.gate.assertHeld(1);
        rig.advance(PAST_A_TICK);
        assertThat(requests("GetOutputFixed")).isEqualTo(before);

        rig.gate.runNext();

        assertThat(requests("GetOutputFixed")).isEqualTo(before + 1);
    }

    /** What a browse is told of the count it began with: a list counted lost since is not to be stood by. */
    @Test
    void aBrowseBegunBeforeTheListWasLastCountedLostIsNotToBeStoodBy() {
        heard();
        long since = rig.link.favouritesLosses();
        askedUnderALapse(() -> rig.favourites.request());
        assertThat(rig.link.favouritesLosses()).isGreaterThan(since);

        assertThat(rig.link.favouritesHeard(since)).isFalse();
        assertThat(rig.link.favouritesHeard(rig.link.favouritesLosses())).isTrue();
    }
}
