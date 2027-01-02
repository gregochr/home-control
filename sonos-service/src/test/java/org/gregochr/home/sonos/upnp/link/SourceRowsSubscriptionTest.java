package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;

import java.time.Duration;
import java.util.Map;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The rows of ADR-0045's table that a subscription itself can tell: when a change may have been missed. */
class SourceRowsSubscriptionTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final int LEASE = 600;

    private SubHarness harness;

    @BeforeEach
    void subscribe() {
        harness = new SubHarness(TestTimings.normal(), false);
        harness.grant(SID, LEASE);
        harness.acceptUnsubscribe();
        harness.ensure();
        assertThat(harness.lost).as("not heard before it is granted").containsExactly(KEY);
        harness.lost.clear();
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    private void renew() {
        harness.manager.renew(KEY, harness.manager.generationOf(KEY));
    }

    @Test
    void aQuietHourOfRenewalsInTimeLosesNothing() {
        for (int minute = 0; minute < 60; minute += 5) {
            harness.clock.advance(Duration.ofMinutes(5));
            renew();
        }

        assertThat(harness.seen("SUBSCRIBE")).hasSizeGreaterThan(12);
        assertThat(harness.lost).isEmpty();
    }

    @Test
    void lostByARenewalThatFailed() {
        harness.speaker.always(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Answer(500, "", Map.of()));

        renew();

        assertThat(harness.lost).contains(KEY);
    }

    @Test
    void lostByARenewalThatCameLaterThanTheExpiry() {
        harness.clock.advance(Duration.ofSeconds(LEASE));

        renew();

        assertThat(harness.lost).containsExactly(KEY);
        assertThat(harness.fullReads).contains(KEY);
    }

    @Test
    void lostByANewSid() {
        harness.grant("uuid:FAKE-SID-2", LEASE);

        renew();

        assertThat(harness.lost).containsExactly(KEY);
    }

    @Test
    void lostByARenewalTheSpeakerNoLongerKnows() {
        harness.speaker.once(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Answer(412, "", Map.of()));

        renew();

        assertThat(harness.lost).contains(KEY);
    }

    @Test
    void lostByALeaseThatRanOutUnrenewed() {
        harness.clock.advance(Duration.ofSeconds(LEASE));

        harness.manager.sweep();

        assertThat(harness.lost).contains(KEY);
    }

    @Test
    void lostByTheSubscriptionBeingDropped() {
        harness.manager.sync(Map.of(), java.util.Set.of());

        assertThat(harness.lost).containsExactly(KEY);
    }

    @Test
    void renewalsThatGoOnFailingSayTheSourceIsLostOnce() {
        harness.speaker.always(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Answer(500, "", Map.of()));
        renew();
        int asked = harness.seen("SUBSCRIBE").size();

        for (int round = 0; round < 3; round++) {
            harness.scheduler.advance(Duration.ofMinutes(10));
        }

        assertThat(harness.seen("SUBSCRIBE")).as("retried").hasSizeGreaterThanOrEqualTo(asked + 3);
        assertThat(harness.lost).containsExactly(KEY);
    }

    @Test
    void aLeaseThatHasRunOutIsNotLiveBeforeAnythingHasSweptIt() {
        assertThat(harness.manager.live(KEY)).isTrue();

        harness.clock.advance(Duration.ofSeconds(LEASE));

        assertThat(harness.manager.live(KEY)).isFalse();
    }

    @Test
    void droppingASubscriptionThatWasNeverGrantedLosesNothingMore() {
        harness.close();
        harness = new SubHarness(TestTimings.normal(), false);
        harness.speaker.always(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Answer(500, "", Map.of()));
        harness.ensure();

        harness.manager.sync(Map.of(), java.util.Set.of());

        assertThat(harness.lost).containsExactly(KEY);
    }

    @Test
    void aSubscriptionWhoseSpeakerSendsNothingIsNotLive() {
        assertThat(harness.manager.live(KEY)).isTrue();

        harness.scheduler.advance(TestTimings.normal().initialEventWait());

        assertThat(harness.manager.live(KEY)).isFalse();
    }
    @Test
    void aSourceNeverSubscribedToIsNotLive() {
        assertThat(harness.manager.live(new LinkKey(FakeIds.player(9), EventService.AV_TRANSPORT))).isFalse();
    }
}
