package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A service says what it does not know (ADR-0045); the deck shows the same with or without it. */
@Tag("pact")
class UnknownMemberPactTest {

    private static final V4Pact PACT = HuePacts.pact(new PactBuilder("deck-adapter", HuePacts.PROVIDER,
        PactSpecVersion.V4));

    @Test
    void aBridgeThatSaysWhatItDoesNotKnowShowsAsItWouldWithoutSayingSo() {
        PactFeed feed = new PactFeed(ServiceName.HUE, PACT);
        feed.apply(HuePacts.SNAPSHOT);

        assertThat(feed.apply(HuePacts.UNTRIED)).isEqualTo(StreamApplier.Result.STATE);

        assertThat(PactFeed.content(PACT, HuePacts.UNTRIED)).contains("\"unknown\":[\"online\"]");
        assertThat(feed.mirror().view("bridge/home")).hasValue(new HueHomeView(false));
    }
}
