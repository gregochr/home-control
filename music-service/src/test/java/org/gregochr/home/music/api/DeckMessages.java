package org.gregochr.home.music.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Predicate;

import org.gregochr.home.music.config.MusicFiles;
import org.gregochr.home.music.library.EntryState;
import org.gregochr.home.music.library.LibraryState;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestComponent;

/**
 * The messages {@link MusicDeckPactTest} verifies, each made by the running service: a subscriber of its own state
 * store, the list file changed as the message needs, the first event that is the message's, written by the service's
 * own codec.
 */
@TestComponent
class DeckMessages {

    private static final String DINNER = "entries/dinner";
    private static final String ALBUM = """
        entries:
          calm: { name: Calm, item: { provider: global-player, type: station, id: global_svc_374 } }
          dinner: { name: Dinner, item: { provider: apple-music, type: album, id: 1234567890 } }
        """;

    private final Path file;
    private final ManualScheduler scheduler;
    private final StateStore store;
    private final EventCodec codec;

    DeckMessages(@Value("${music.file}") String file, ManualScheduler scheduler, StateStore store, EventCodec codec) {
        this.file = Path.of(file);
        this.scheduler = scheduler;
        this.store = store;
        this.codec = codec;
    }

    /** Writes the list and lets the service read it, twice alike. */
    void list(String content) {
        try {
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        scheduler.advance(Duration.ofSeconds(6));
        scheduler.advance(Duration.ZERO);
    }

    String snapshot() throws InterruptedException {
        return first(() -> { }, EventProbe.snapshot());
    }

    String changed() throws InterruptedException {
        return first(() -> list(ALBUM), EventProbe.state(DINNER,
            state -> state.reported() instanceof EntryState entry && "album".equals(entry.item().type())));
    }

    String gone() throws InterruptedException {
        return first(() -> list(MusicFiles.CALM_ONLY),
            EventProbe.state(DINNER, state -> state.reported() instanceof GoneState));
    }

    String stale() throws InterruptedException {
        return first(() -> list(MusicFiles.ONE_WRONG), EventProbe.state("library/home",
            state -> state.reported() instanceof LibraryState library && "stale".equals(library.list())));
    }

    String occurrence() throws InterruptedException {
        return first(() -> list(MusicFiles.CALM_ONLY), EventProbe.occurrence("library/home"));
    }

    private String first(Runnable trigger, Predicate<Event> wanted) throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, trigger, wanted));
    }
}
