package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.junit.MockServerConfig;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import org.gregochr.home.platform.client.follow.FollowKit;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What the adapter reads from hue-service's event stream (STEP-5, 5c). One test writes {@code pacts/} (the refused
 * open, run against Pact's mock server, so the file is written by exactly one test and is the same bytes in every
 * run); every other test feeds one message of that same pact to the real decoder and mirror. hue-service verifies the
 * file in {@code HuePactVerificationTest}.
 */
@Tag("pact")
class HueEventsPactTest {

    private static final V4Pact PACT = HuePacts.built();
    private static final String LOUNGE = "rooms/lounge";

    @Test
    void thePactHasItsMessagesAndTheRefusal() {
        assertThat(PACT.getInteractions()).extracting(interaction -> interaction.getDescription())
            .containsExactlyInAnyOrder(HuePacts.SNAPSHOT, HuePacts.PENDING, HuePacts.RECALL_PENDING,
                HuePacts.BRIGHTNESS_PENDING, HuePacts.MIREK_PENDING, HuePacts.RAMPING, HuePacts.NO_RAMP,
                HuePacts.STALE, HuePacts.ZONE_GONE, HuePacts.FAILED,
                HuePacts.SUCCEEDED, HuePacts.BRIDGE_OFFLINE, HuePacts.OCCURRENCE, HuePacts.UNTRIED,
                HuePacts.REFUSED);
    }

    @Test
    void aSnapshotShowsALitRoomAZoneWithASceneAndTheBridgeOnline() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);

        assertThat(feed.apply(HuePacts.SNAPSHOT)).isEqualTo(MirrorFeed.Applied.SNAPSHOT);

        assertThat(feed.mirror().epoch()).isEqualTo(PactBodies.EPOCH);
        assertThat(feed.mirror().view(LOUNGE)).hasValue(new HueGroupView(true, false, true, 40.0, null, null, null,
            null, false));
        assertThat(feed.mirror().view("zones/guest_room")).hasValue(new HueGroupView(true, false, null, null,
            "guest_room_relax", null, null, null, false));
        assertThat(feed.mirror().view("bridge/home")).hasValue(new HueHomeView(true));
        assertThat(feed.mirror().views()).hasSize(3);
    }

    @Test
    void aPendingLightingChangeShowsAsDesired() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.apply(HuePacts.PENDING)).isEqualTo(MirrorFeed.Applied.STATE);

        assertThat(feed.mirror().view(LOUNGE)).hasValue(new HueGroupView(true, false, null, null, null, true, null,
            null, true));
    }

    @Test
    void aPendingSceneRecallShowsTheSceneAsDesired() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.apply(HuePacts.RECALL_PENDING)).isEqualTo(MirrorFeed.Applied.STATE);

        assertThat(feed.mirror().view("zones/guest_room")).hasValue(new HueGroupView(true, false, null, null, null,
            null, null, "guest_room_relax", true));
    }

    @Test
    void aPendingBrightnessChangeHasNoDesiredSceneBecauseAManualChangeClearedIt() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.apply(HuePacts.BRIGHTNESS_PENDING)).isEqualTo(MirrorFeed.Applied.STATE);

        assertThat(feed.mirror().view(LOUNGE)).hasValue(new HueGroupView(true, false, null, null, null, null, 60.0,
            null, true));
    }

    @Test
    void aPendingColourTemperatureChangeShowsAsDesiredOnAndTheDeckIgnoresItsMirek() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.apply(HuePacts.MIREK_PENDING)).isEqualTo(MirrorFeed.Applied.STATE);

        assertThat(feed.mirror().view(LOUNGE)).hasValue(new HueGroupView(true, false, null, null, null, true, null,
            null, true));
    }

    @Test
    void aRoomWithARampShowsExactlyAsOneWithNoRampBecauseTheDeckIgnoresTheMember() {
        PactFeed ramping = new PactFeed(ServiceName.HUE, PACT);
        PactFeed idle = new PactFeed(ServiceName.HUE, PACT);
        ramping.apply(HuePacts.SNAPSHOT);
        idle.apply(HuePacts.SNAPSHOT);

        assertThat(ramping.apply(HuePacts.RAMPING)).isEqualTo(MirrorFeed.Applied.STATE);
        assertThat(idle.apply(HuePacts.NO_RAMP)).isEqualTo(MirrorFeed.Applied.STATE);

        HueGroupView lit = new HueGroupView(true, false, true, 40.0, null, null, null, null, false);
        assertThat(ramping.mirror().view(LOUNGE)).hasValue(lit);
        assertThat(idle.mirror().view(LOUNGE)).hasValue(lit);
        assertThat(PactFeed.content(PACT, HuePacts.RAMPING)).contains("\"ramp\":{");
        assertThat(PactFeed.content(PACT, HuePacts.NO_RAMP)).contains("\"ramp\":null");
    }

    @Test
    void aDroppedStaleCommandFromTheDeckIsKeptAsAFailureWithoutAProblem() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.apply(HuePacts.STALE)).isEqualTo(MirrorFeed.Applied.COMMAND);

        assertThat(feed.mirror().latestFailure()).isEqualTo(new CommandOutcome(LOUNGE, "toggle", "dropped_stale",
            null, PactBodies.DECK, Instant.parse("2026-12-10T12:00:00Z")));
    }

    @Test
    void aZoneThatHasGoneShowsAsGone() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.apply(HuePacts.ZONE_GONE)).isEqualTo(MirrorFeed.Applied.STATE);

        assertThat(feed.mirror().view("zones/guest_room")).hasValue(new HueGroupView(null, true, null, null, null,
            null, null, null, false));
    }

    @Test
    void aFailedCommandFromTheDeckIsKeptWithItsProblemAndTime() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);
        CommandOutcome decoded = ((Envelope.CommandEvent) feed.decode(HuePacts.FAILED)).outcome();

        assertThat(feed.apply(HuePacts.FAILED)).isEqualTo(MirrorFeed.Applied.COMMAND);

        assertThat(decoded.problemType()).isNotNull();
        assertThat(decoded.finishedAt()).isNotNull();
        assertThat(feed.mirror().latestFailure()).isEqualTo(new CommandOutcome(LOUNGE, "toggle", "failed",
            "urn:home-control:problem:device-offline", PactBodies.DECK, Instant.parse("2026-12-10T12:00:00Z")));
    }

    @Test
    void aSucceededCommandFromTheDeckIsReadAndNotKeptAsAFailure() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);
        CommandOutcome decoded = ((Envelope.CommandEvent) feed.decode(HuePacts.SUCCEEDED)).outcome();

        assertThat(feed.apply(HuePacts.SUCCEEDED)).isEqualTo(MirrorFeed.Applied.IGNORED);

        assertThat(decoded.status()).isEqualTo("succeeded");
        assertThat(decoded.finishedAt()).isNotNull();
        assertThat(decoded.problemType()).isNull();
        assertThat(feed.mirror().latestFailure()).isNull();
    }

    @Test
    void theBridgeGoingOfflineShowsAsOffline() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.apply(HuePacts.BRIDGE_OFFLINE)).isEqualTo(MirrorFeed.Applied.STATE);

        assertThat(feed.mirror().view("bridge/home")).hasValue(new HueHomeView(false));
    }

    @Test
    void anOccurrenceIsReadForItsPlaceInTheRunAndIgnored() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.decode(HuePacts.OCCURRENCE)).isEqualTo(new Envelope.Other(PactBodies.EPOCH, 7));
        assertThat(feed.apply(HuePacts.OCCURRENCE)).isEqualTo(MirrorFeed.Applied.IGNORED);
    }

    /**
     * The one test that writes the pact file: the refused open, run against Pact's mock server. It is a class of its
     * own because Pact's extension applies to every test of the class it is registered on, and the message tests
     * need no mock server.
     */
    @Nested
    @Tag("pact")
    @ExtendWith(PactConsumerTestExt.class)
    class WritesThePact {

        @Pact(consumer = "deck-adapter", provider = HuePacts.PROVIDER)
        V4Pact eventsPact(PactBuilder builder) {
            return HuePacts.pact(builder);
        }

        @Test
        @PactTestFor(providerName = HuePacts.PROVIDER, pactMethod = "eventsPact", pactVersion = PactSpecVersion.V4)
        @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
        void aRefusedOpenEndsTheSessionAsRefusedWithTheRetryAfter(MockServer server) throws Exception {
            FollowKit.Refused result = PactFeed.openAgainst(ServiceName.HUE, server);

            assertThat(result.end()).isEqualTo("REFUSED");
            assertThat(result.retryAfter()).isEqualTo(PactBodies.RETRY_AFTER);
        }
    }
}
