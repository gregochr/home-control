package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import org.gregochr.home.platform.client.follow.FollowKit;
import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What the adapter reads from music-service's event stream (STEP-12B section 8): every message of the pact goes
 * through the real decoder and mirror, and one test writes {@code pacts/}, which music-service verifies.
 */
@Tag("pact")
class MusicEventsPactTest {

    private static final V4Pact PACT = MusicPacts.built();

    @Test
    void thePactHasItsMessagesAndTheRefusal() {
        assertThat(PACT.getInteractions()).extracting(interaction -> interaction.getDescription())
            .containsExactlyInAnyOrder(MusicPacts.SNAPSHOT, MusicPacts.CHANGED, MusicPacts.GONE, MusicPacts.STALE,
                MusicPacts.OCCURRENCE, MusicPacts.REFUSED);
    }

    @Test
    void aSnapshotGivesTheEntriesAndTheStateOfTheList() {
        PactFeed feed = new PactFeed(ServiceName.MUSIC, PACT);

        assertThat(feed.apply(MusicPacts.SNAPSHOT)).isEqualTo(MirrorFeed.Applied.SNAPSHOT);

        assertThat(feed.mirror().view("library/home")).contains(new MusicHomeView(true, "ok"));
        assertThat(feed.mirror().view("entries/calm")).contains(new MusicEntryView(false, "Dinner",
            new MusicItem(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION, "global_svc_374"), null));
        assertThat(feed.mirror().view("entries/dinner")).contains(new MusicEntryView(false, "Dinner",
            new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST,
                "pl.0123456789abcdef0123456789abcdef"), true));
    }

    @Test
    void theChangesAfterItAreAppliedAndTheOccurrenceIsNot() {
        PactFeed feed = new PactFeed(ServiceName.MUSIC, PACT);
        feed.apply(MusicPacts.SNAPSHOT);

        assertThat(feed.apply(MusicPacts.CHANGED)).isEqualTo(MirrorFeed.Applied.STATE);
        assertThat(feed.mirror().view("entries/dinner")).contains(new MusicEntryView(false, "Dinner",
            new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1234567890"), null));
        assertThat(feed.apply(MusicPacts.GONE)).isEqualTo(MirrorFeed.Applied.STATE);
        assertThat(feed.mirror().view("entries/dinner")).contains(new MusicEntryView(true, null, null, null));
        assertThat(feed.apply(MusicPacts.STALE)).isEqualTo(MirrorFeed.Applied.STATE);
        assertThat(feed.mirror().view("library/home")).contains(new MusicHomeView(true, "stale"));
        assertThat(feed.apply(MusicPacts.OCCURRENCE)).isEqualTo(MirrorFeed.Applied.IGNORED);
    }

    /** The one test that writes the pact file: the refused open, run against Pact's mock server. */
    @Nested
    @Tag("pact")
    @ExtendWith(PactConsumerTestExt.class)
    class WritesThePact {

        @Pact(consumer = "deck-adapter", provider = MusicPacts.PROVIDER)
        V4Pact eventsPact(PactBuilder builder) {
            return MusicPacts.pact(builder);
        }

        @Test
        @PactTestFor(providerName = MusicPacts.PROVIDER, pactMethod = "eventsPact",
            pactVersion = PactSpecVersion.V4)
        void aRefusedOpenEndsTheSessionAsRefusedWithTheRetryAfter(MockServer server) throws Exception {
            FollowKit.Refused result = PactFeed.openAgainst(ServiceName.MUSIC, server);

            assertThat(result.end()).isEqualTo("REFUSED");
            assertThat(result.retryAfter()).isEqualTo(PactBodies.RETRY_AFTER);
        }
    }
}
