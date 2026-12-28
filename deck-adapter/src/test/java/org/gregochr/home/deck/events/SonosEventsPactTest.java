package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.consumer.junit.MockServerConfig;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What the adapter reads from sonos-service's event stream (STEP-5, 5c). One test writes {@code pacts/} (the refused
 * open, run against Pact's mock server, so the file is written by exactly one test and is the same bytes in every
 * run); every other test feeds one message of that same pact to the real decoder and mirror. sonos-service verifies
 * the file in {@code SonosPactVerificationTest}.
 */
@Tag("pact")
class SonosEventsPactTest {

    private static final V4Pact PACT = SonosPacts.built();
    private static final String LOUNGE = "rooms/lounge";
    private static final List<String> BOTH = List.of("bed1", "lounge");

    @Test
    void thePactHasItsMessagesAndTheRefusal() {
        assertThat(PACT.getInteractions()).extracting(interaction -> interaction.getDescription())
            .containsExactlyInAnyOrder(SonosPacts.SNAPSHOT, SonosPacts.PENDING, SonosPacts.STREAM_TITLE,
                SonosPacts.FAVOURITE, SonosPacts.ITEM, SonosPacts.STATION,
                SonosPacts.MUTED_PENDING, SonosPacts.RAMPING, SonosPacts.NO_RAMP,
                SonosPacts.STALE,
                SonosPacts.ROOM_GONE,
                SonosPacts.FAILED, SonosPacts.SUCCEEDED, SonosPacts.HOUSEHOLD_OFFLINE, SonosPacts.OCCURRENCE,
                SonosPacts.REFUSED);
    }

    @Test
    void aSnapshotShowsAPlayingGroupedRoomAndTheHouseholdOnline() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);

        assertThat(feed.apply(SonosPacts.SNAPSHOT)).isEqualTo(StreamApplier.Result.SNAPSHOT);

        assertThat(feed.mirror().epoch()).isEqualTo(PactBodies.EPOCH);
        assertThat(feed.mirror().view(LOUNGE)).hasValue(new SonosRoomView(true, false, "PLAYING", 20, false, BOTH,
            "Track A", "Artist A", null, null, null, null, null, null, null));
        assertThat(feed.mirror().view("household/home")).hasValue(new SonosHomeView(true));
        assertThat(feed.mirror().views()).hasSize(2);
    }

    @Test
    void pendingVolumeAndGroupingShowAsDesired() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.PENDING)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(feed.mirror().view(LOUNGE)).hasValue(new SonosRoomView(true, false, null, null, null, null, null,
            null, null, null, null, 35, BOTH, null, null));
    }

    @Test
    void aRoomThatPlaysAStreamWithNoTrackShowsTheStreamTitle() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.STREAM_TITLE)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(feed.mirror().view("rooms/lounge")).hasValue(new SonosRoomView(true, false, "PLAYING", null, null,
            null, null, null, "Stream A", null, null, null, null, null, null));
    }

    @Test
    void aRoomLoadedWithAFavouriteShowsItsKey() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.FAVOURITE)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(feed.mirror().view(LOUNGE)).hasValue(new SonosRoomView(true, false, "PLAYING", null, null,
            null, null, null, null, "radio_one", null, null, null, null, null));
    }

    @Test
    void aRoomLoadedWithAMusicItemShowsItsProviderTypeAndId() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.ITEM)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(feed.mirror().view(LOUNGE)).hasValue(new SonosRoomView(true, false, "PLAYING", null, null,
            null, null, null, null, null, new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM,
                "1234567890"), null, null, null, null));
    }

    @Test
    void aRoomThatPlaysARadioStationShowsItsItem() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.STATION)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(feed.mirror().view(LOUNGE)).hasValue(new SonosRoomView(true, false, "PLAYING", null, null,
            null, null, null, null, null, new MusicItem(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION,
                "global_svc_374"), null, null, null, null));
    }

    @Test
    void aMutedRoomWithAPendingUnmuteShowsBothTheReportedAndTheDesiredMute() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.MUTED_PENDING)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(feed.mirror().view(LOUNGE)).hasValue(new SonosRoomView(true, false, null, null, null, null, null,
            null, null, null, null, null, null, true, false));
    }

    @Test
    void aRoomWithARampShowsExactlyAsOneWithNoRampBecauseTheDeckIgnoresTheMember() {
        PactFeed ramping = new PactFeed(ServiceName.SONOS, PACT);
        PactFeed idle = new PactFeed(ServiceName.SONOS, PACT);
        ramping.apply(SonosPacts.SNAPSHOT);
        idle.apply(SonosPacts.SNAPSHOT);

        assertThat(ramping.apply(SonosPacts.RAMPING)).isEqualTo(StreamApplier.Result.STATE);
        assertThat(idle.apply(SonosPacts.NO_RAMP)).isEqualTo(StreamApplier.Result.STATE);

        SonosRoomView playing = new SonosRoomView(true, false, "PLAYING", 20, null, null, null, null, null, null, null,
            null, null, null, null);
        assertThat(ramping.mirror().view(LOUNGE)).hasValue(playing);
        assertThat(idle.mirror().view(LOUNGE)).hasValue(playing);
        assertThat(PactFeed.content(PACT, SonosPacts.RAMPING)).contains("\"ramp\":{");
        assertThat(PactFeed.content(PACT, SonosPacts.NO_RAMP)).contains("\"ramp\":null");
    }

    @Test
    void aDroppedStaleCommandFromTheDeckIsKeptAsAFailureWithoutAProblem() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.STALE)).isEqualTo(StreamApplier.Result.COMMAND);

        assertThat(feed.mirror().latestFailure()).isEqualTo(new CommandOutcome("rooms/lounge", "set-volume",
            "dropped_stale", null, PactBodies.DECK, Instant.parse("2026-12-10T12:00:00Z")));
    }

    @Test
    void aRoomThatHasGoneShowsAsGone() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.ROOM_GONE)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(feed.mirror().view("rooms/bed1")).hasValue(new SonosRoomView(null, true, null, null, null, null,
            null, null, null, null, null, null, null, null, null));
    }

    @Test
    void aFailedCommandFromTheDeckIsKeptWithItsProblemAndTime() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);
        CommandOutcome decoded = ((Envelope.CommandEvent) feed.decode(SonosPacts.FAILED)).outcome();

        assertThat(feed.apply(SonosPacts.FAILED)).isEqualTo(StreamApplier.Result.COMMAND);

        assertThat(decoded.problemType()).isNotNull();
        assertThat(decoded.finishedAt()).isNotNull();
        assertThat(feed.mirror().latestFailure()).isEqualTo(new CommandOutcome(LOUNGE, "playpause", "failed",
            "urn:home-control:problem:device-offline", PactBodies.DECK, Instant.parse("2026-12-10T12:00:00Z")));
    }

    @Test
    void aSucceededCommandFromTheDeckIsReadAndNotKeptAsAFailure() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);
        CommandOutcome decoded = ((Envelope.CommandEvent) feed.decode(SonosPacts.SUCCEEDED)).outcome();

        assertThat(feed.apply(SonosPacts.SUCCEEDED)).isEqualTo(StreamApplier.Result.IGNORED);

        assertThat(decoded.status()).isEqualTo("succeeded");
        assertThat(decoded.finishedAt()).isNotNull();
        assertThat(decoded.problemType()).isNull();
        assertThat(feed.mirror().latestFailure()).isNull();
    }

    @Test
    void theHouseholdGoingOfflineShowsAsOffline() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.apply(SonosPacts.HOUSEHOLD_OFFLINE)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(feed.mirror().view("household/home")).hasValue(new SonosHomeView(false));
    }

    @Test
    void anOccurrenceIsReadForItsPlaceInTheRunAndIgnored() {
        PactFeed feed = new PactFeed(ServiceName.SONOS, PACT);
        feed.apply(SonosPacts.SNAPSHOT);

        assertThat(feed.decode(SonosPacts.OCCURRENCE)).isEqualTo(new Envelope.Other(PactBodies.EPOCH, 7));
        assertThat(feed.apply(SonosPacts.OCCURRENCE)).isEqualTo(StreamApplier.Result.IGNORED);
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

        @Pact(consumer = "deck-adapter", provider = SonosPacts.PROVIDER)
        V4Pact eventsPact(PactBuilder builder) {
            return SonosPacts.pact(builder);
        }

        @Test
        @PactTestFor(providerName = SonosPacts.PROVIDER, pactMethod = "eventsPact", pactVersion = PactSpecVersion.V4)
        @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
        void aRefusedOpenEndsTheSessionAsRefusedWithTheRetryAfter(MockServer server) throws Exception {
            StreamSession.Result result = PactFeed.openAgainst(ServiceName.SONOS, server);

            assertThat(result.end()).isEqualTo(StreamSession.End.REFUSED);
            assertThat(result.retryAfter()).isEqualTo(PactBodies.RETRY_AFTER);
        }
    }
}
