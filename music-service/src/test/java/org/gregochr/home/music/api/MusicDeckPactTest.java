package org.gregochr.home.music.api;

import java.nio.file.Path;

import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.StateChangeAction;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import org.gregochr.home.music.config.ManualTime;
import org.gregochr.home.music.config.MusicFiles;
import org.gregochr.home.music.config.MusicServiceApplication;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Verifies the pact deck-adapter wrote for music-service (STEP-12B section 8, 12.3d) from the committed {@code pacts/}
 * folder. Every message is made by the running service: a subscriber of its own state store, the list file changed as
 * the provider state says, the first event that is the message's, written by the service's own codec. The refused open
 * goes through MockMvc with the real filters, with the address's subscriber slots filled.
 */
@Tag("pact")
@Provider("music-service")
@au.com.dius.pact.provider.junitsupport.Consumer("deck-adapter")
@PactFolder("${pact.rootDir}")
@DirtiesContext
@SpringBootTest(classes = MusicServiceApplication.class, properties = "music.country=GB")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({ManualTime.class, DeckMessages.class})
class MusicDeckPactTest {

    private static final Path FILE = MusicFiles.temporary(MusicFiles.GOOD);
    private static final String ADDRESS = "127.0.0.1";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("music.file", FILE::toString);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DeckMessages messages;

    @Autowired
    private SubscriberSlots slots;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        context.setTarget(context.getInteraction().isAsynchronousMessage() ? new MessageTestTarget()
            : new Spring7MockMvcTestTarget(mvc));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State({"the list is right and has a station and a shuffled playlist",
        "an entry of the list is changed to an album",
        "an entry is taken out of the list", "the list file has a mistake in one entry", "the list is changed"})
    void aGoodList() {
        messages.list(MusicFiles.GOOD);
    }

    @State("this address already holds 8 event streams")
    void fullAddress() {
        for (int i = 0; i < SubscriberSlots.PER_ADDRESS; i++) {
            slots.acquire(ADDRESS);
        }
    }

    @State(value = "this address already holds 8 event streams", action = StateChangeAction.TEARDOWN)
    void fullAddressEnded() {
        for (int i = 0; i < SubscriberSlots.PER_ADDRESS; i++) {
            slots.release(ADDRESS);
        }
    }

    @PactVerifyProvider("a snapshot with a station, a shuffled playlist and a list that is ok")
    String snapshot() throws InterruptedException {
        return messages.snapshot();
    }

    @PactVerifyProvider("a state event for an entry that has changed")
    String changed() throws InterruptedException {
        return messages.changed();
    }

    @PactVerifyProvider("a state event for an entry taken out of the list")
    String gone() throws InterruptedException {
        return messages.gone();
    }

    @PactVerifyProvider("a state event for a list that is stale")
    String stale() throws InterruptedException {
        return messages.stale();
    }

    @PactVerifyProvider("an occurrence for a catalogue change")
    String occurrence() throws InterruptedException {
        return messages.occurrence();
    }
}
