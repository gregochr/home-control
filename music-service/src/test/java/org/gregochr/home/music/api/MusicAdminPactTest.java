package org.gregochr.home.music.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import org.gregochr.home.music.apple.StubApple;
import org.gregochr.home.music.config.ManualTime;
import org.gregochr.home.music.config.MusicFiles;
import org.gregochr.home.music.config.MusicServiceApplication;
import org.gregochr.home.music.provider.Found;
import org.gregochr.home.music.provider.Searcher;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Verifies the pact admin-app wrote for music-service (STEP-12B section 8, 12.3e) from the committed {@code pacts/}
 * folder, over MockMvc with the real filters. The service is on the tests' clock and Apple is a stub. A turn that never
 * comes and a refusal of a term the app's own checks let through cannot be arranged in the service from outside, so the
 * searcher is wrapped and refuses those two made-up terms with the problems the real one and the controller give.
 */
@Tag("pact")
@Provider("music-service")
@au.com.dius.pact.provider.junitsupport.Consumer("admin-app")
@PactFolder("${pact.rootDir}")
@DirtiesContext
@SpringBootTest(classes = MusicServiceApplication.class, properties = "music.country=GB")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({ManualTime.class, MusicAdminPactTest.RefusingSearcher.class})
class MusicAdminPactTest {

    private static final Path FILE = MusicFiles.temporary(MusicFiles.GOOD);

    @TestConfiguration(proxyBeanMethods = false)
    static class RefusingSearcher {

        @Bean
        static BeanPostProcessor refusingSearcher() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    return bean instanceof Searcher real ? refusing(real) : bean;
                }
            };
        }

        private static Searcher refusing(Searcher real) {
            return new Searcher() {
                @Override
                public void requireAvailable() {
                    real.requireAvailable();
                }

                @Override
                public List<Found> search(MusicItem.Type type, String term) {
                    switch (term) {
                        case "busy words" -> throw refusal(ProblemType.BUSY);
                        case "refused words" -> throw refusal(ProblemType.INVALID_REQUEST);
                        default -> {
                            return real.search(type, term);
                        }
                    }
                }
            };
        }

        private static CommandRejectedException refusal(ProblemType type) {
            return new CommandRejectedException(new Problem(type, "Refused", "Refused for the pact", Map.of()));
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("music.file", FILE::toString);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ManualScheduler scheduler;

    @Autowired
    private StubApple apple;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        context.setTarget(new Spring7MockMvcTestTarget(mvc));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    /** Writes the list and lets the service read it: the states that need it arrange it whatever ran before. */
    private void list(String content) throws IOException {
        Files.writeString(FILE, content);
        scheduler.advance(Duration.ofSeconds(6));
        scheduler.advance(Duration.ZERO);
    }

    @State("the list file has a mistake in one entry, so the last good list is served")
    void aStaleList() throws IOException {
        list(MusicFiles.GOOD);
        list(MusicFiles.ONE_WRONG);
    }

    @State("the list has a station and a shuffled playlist and Apple can be searched")
    void aGoodList() throws IOException {
        list(MusicFiles.GOOD);
    }

    @State("apple has an album and its artist for the term")
    void appleHasAnAlbum() {
        apple.answer(StubApple.results(StubApple.album(1234567890L, "An album", "An artist")));
    }

    @State({"apple can be searched", "every turn to ask apple is taken", "the term is one the service refuses"})
    void nothingToArrange() {
        apple.answer(StubApple.results());
    }

    @State("apple does not answer")
    void appleIsSilent() {
        apple.answer(new Exchange.TimedOut());
    }
}
