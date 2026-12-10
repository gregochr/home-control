package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PLAYER;
import static org.gregochr.home.sonos.upnp.link.SubHarness.event;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A SUBSCRIBE the speaker refuses or does not answer (and a renewal that falls back to one) leaves the key without
 * events until a retry is granted: it counts as silent from the first refusal, is logged once with its kind, and the
 * recovery is logged once.
 */
class SubscriptionManagerRefusalTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final String WARNING = "A speaker did not accept a subscription";
    private static final String RECOVERY = "A speaker accepted a subscription it had refused";

    private SubHarness h;

    private void start(Duration callTimeout) {
        h = new SubHarness(TestTimings.of(callTimeout, Duration.ofSeconds(2), Duration.ofSeconds(1),
            Duration.ofSeconds(4)), false);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    private static List<ILoggingEvent> lines(LogCapture log, String start) {
        return log.events().stream().filter(event -> event.getFormattedMessage().startsWith(start)).toList();
    }

    @ParameterizedTest
    @CsvSource({"500,OTHER", "412,PRECONDITION_FAILED"})
    void aRefusedSubscribeIsSilentAtOnceWarnedOnceAcrossRetriesAndTheGrantPlusFirstEventClearsIt(int status,
                                                                                               String kind) {
        start(Duration.ofSeconds(20));
        Answer refused = new Answer(status, "", Map.of());
        h.speaker.once(FakeSpeaker.subscribe(PATH), refused);
        h.speaker.once(FakeSpeaker.subscribe(PATH), refused);
        h.speaker.once(FakeSpeaker.subscribe(PATH), refused);
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        try (LogCapture log = new LogCapture()) {
            h.ensure();
            assertThat(h.manager.anySilent()).as("silent from the first refusal").isTrue();
            assertThat(h.silenceChanges.get()).isEqualTo(1);
            assertThat(h.fullReads).isEmpty();

            h.scheduler.advance(Duration.ofSeconds(1));
            h.scheduler.advance(Duration.ofSeconds(2));
            assertThat(h.seen("SUBSCRIBE")).hasSize(3);
            assertThat(h.silenceChanges.get()).as("told once, not per retry").isEqualTo(1);
            assertThat(lines(log, WARNING)).as("one WARN across the retries").hasSize(1);
            assertThat(lines(log, RECOVERY)).isEmpty();

            h.scheduler.advance(Duration.ofSeconds(4));
            assertThat(h.manager.activeCount()).isEqualTo(1);
            assertThat(h.manager.anySilent()).as("granted, but no event yet").isTrue();
            assertThat(lines(log, RECOVERY)).hasSize(1);

            String token = h.token(3);
            h.manager.deliver(token, event(SID_1, 0));
            assertThat(h.manager.anySilent()).isFalse();
            assertThat(h.silenceChanges.get()).isEqualTo(2);

            List<ILoggingEvent> warnings = lines(log, WARNING);
            assertThat(warnings).hasSize(1);
            assertThat(warnings.get(0).getLevel()).isEqualTo(Level.WARN);
            assertThat(warnings.get(0).getFormattedMessage()).contains("result=" + kind)
                .contains("player=" + PLAYER.hashed());
            assertThat(lines(log, RECOVERY).get(0).getLevel()).isEqualTo(Level.INFO);
            assertThat(log.everything()).as("no sid, token, callback or address").noneMatch(line ->
                line.contains(SID_1) || line.contains(token) || line.contains("/notify/")
                    || line.contains(SubHarness.BASE) || line.contains(h.address().getHostString()));
        }
    }

    @Test
    void aGrantThatDeliversNothingStillGetsItsFullReadAndTheSilenceIsNotCountedTwice() {
        start(Duration.ofSeconds(20));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.ensure();
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.manager.activeCount()).isEqualTo(1);
        assertThat(h.fullReads).isEmpty();

        h.scheduler.advance(Duration.ofSeconds(10));

        assertThat(h.fullReads).as("the silent subscription is read in full").containsExactly(KEY);
        h.manager.checkInitial(KEY, 2);
        assertThat(h.fullReads).as("once").hasSize(1);
        assertThat(h.manager.anySilent()).isTrue();
        assertThat(h.silenceChanges.get()).as("already silent: not told again").isEqualTo(1);
    }

    @Test
    void aSubscribeThatTimesOutIsSilentAndWarnedWithItsKind() {
        start(Duration.ofMillis(400));
        h.health.reachable(PLAYER);
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, new Answer(500, "", Map.of())));
        try (LogCapture log = new LogCapture()) {
            h.ensure();
            assertThat(h.manager.anySilent()).isTrue();
            assertThat(h.silenceChanges.get()).isEqualTo(1);
            assertThat(lines(log, WARNING)).hasSize(1);
            assertThat(lines(log, WARNING).get(0).getFormattedMessage()).contains("result=TIMED_OUT");
        }
    }

    @Test
    void aSubscribeThatIsDisabledIsNotRetriedAndPlayerHealthSpeaksForIt() {
        start(Duration.ofSeconds(20));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(403, "", Map.of()));
        try (LogCapture log = new LogCapture()) {
            h.ensure();
            assertThat(h.manager.anySilent()).isFalse();
            assertThat(lines(log, WARNING)).isEmpty();
        }
    }

    @Test
    void aRenewalThatFailsForGoodAndIsRetriedLeavesTheKeySilentAndIsWarnedWithItsKind() {
        start(Duration.ofSeconds(20));
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.acceptUnsubscribe();
        try (LogCapture log = new LogCapture()) {
            h.ensure();
            h.manager.deliver(h.token(0), event(SID_1, 0));
            assertThat(h.manager.anySilent()).isFalse();

            h.scheduler.advance(Duration.ofSeconds(1440));

            assertThat(h.manager.anySilent()).as("no events can arrive until the retry is granted").isTrue();
            assertThat(h.silenceChanges.get()).isEqualTo(1);
            assertThat(lines(log, WARNING)).hasSize(1);
            assertThat(lines(log, WARNING).get(0).getFormattedMessage()).contains("result=OTHER");

            h.scheduler.advance(Duration.ofSeconds(1));
            assertThat(lines(log, RECOVERY)).hasSize(1);
            h.manager.deliver(h.token(1), event(SID_2, 0));
            assertThat(h.manager.anySilent()).isFalse();
        }
    }

    @Test
    void aRenewalAnswered412SubscribesAgainAndARefusalOfThatSubscribeIsSilent() {
        start(Duration.ofSeconds(20));
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(412, "", Map.of()));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        try (LogCapture log = new LogCapture()) {
            h.ensure();
            h.manager.deliver(h.token(0), event(SID_1, 0));

            h.scheduler.advance(Duration.ofSeconds(1440));

            assertThat(h.seen("SUBSCRIBE")).as("the renewal, then the fresh SUBSCRIBE").hasSize(3);
            assertThat(h.manager.anySilent()).isTrue();
            assertThat(lines(log, WARNING)).hasSize(1);
            assertThat(lines(log, WARNING).get(0).getFormattedMessage()).contains("result=OTHER");
        }
    }

    @Test
    void aRenewalAnswered412ThatTheFreshSubscribeGrantsIsNeverWarned() {
        start(Duration.ofSeconds(20));
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(412, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        try (LogCapture log = new LogCapture()) {
            h.ensure();
            h.manager.deliver(h.token(0), event(SID_1, 0));

            h.scheduler.advance(Duration.ofSeconds(1440));

            assertThat(h.manager.activeCount()).isEqualTo(1);
            assertThat(lines(log, WARNING)).isEmpty();
            assertThat(lines(log, RECOVERY)).isEmpty();
        }
    }

    @Test
    void droppingARefusedKeyClearsItsSilenceAndAFreshRefusalIsWarnedAgain() {
        start(Duration.ofSeconds(20));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        try (LogCapture log = new LogCapture()) {
            h.ensure();
            assertThat(h.manager.anySilent()).isTrue();

            h.manager.sync(Map.of(), Set.of());
            assertThat(h.manager.anySilent()).isFalse();
            assertThat(h.silenceChanges.get()).isEqualTo(2);

            h.ensure();
            assertThat(h.manager.anySilent()).isTrue();
            assertThat(lines(log, WARNING)).as("a new episode").hasSize(2);
        }
    }

    @Test
    void anInitialEventCheckForAKeyWithNoEntryDoesNothing() {
        start(Duration.ofSeconds(20));
        h.manager.checkInitial(KEY, 1);
        assertThat(h.fullReads).isEmpty();
        assertThat(h.manager.anySilent()).isFalse();
    }
}
