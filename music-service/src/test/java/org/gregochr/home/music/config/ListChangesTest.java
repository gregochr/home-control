package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.music.library.CatalogueBody;
import org.gregochr.home.music.library.EntryState;
import org.gregochr.home.music.library.LibraryKinds;
import org.gregochr.home.music.library.LibraryService;
import org.gregochr.home.music.library.LibraryState;
import org.gregochr.home.music.library.ListProblem;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The file replaced, broken, half-saved, emptied, deleted and put back while the service runs, and a restart with
 * each: the right list, {@code list}, and one event for each real change.
 */
@Tag("spring")
class ListChangesTest {

    private static final Duration PERIOD = Duration.ofSeconds(3);

    @TempDir
    Path directory;

    private Path file() {
        return directory.resolve("music.yaml");
    }

    private void save(String text) throws IOException {
        Files.writeString(file(), text);
    }

    /**
     * A running service and the events it has published. They are read by resuming the stream from a mark: a replay
     * holds every event since then, while events waiting for a live subscriber are replaced by newer state of the
     * same resource, so what a live one receives depends on how fast it is.
     */
    private static final class Running implements AutoCloseable {

        private final ConfigurableApplicationContext context;
        private final ManualScheduler scheduler;
        private final StateStore store;
        private long mark;

        Running(Path file) {
            context = AppRunner.builder(file).run();
            scheduler = context.getBean(ManualScheduler.class);
            store = context.getBean(StateStore.class);
            mark = store.seq();
        }

        /** Two reads, after which a settled change has been taken. */
        void settle() {
            scheduler.advance(PERIOD.multipliedBy(2));
            assertThat(scheduler.failures()).isEmpty();
        }

        void reads(int count) {
            scheduler.advance(PERIOD.multipliedBy(count));
        }

        /** The events published since the last call, in order. */
        List<String> sent() {
            RecordingSubscriber replay = new RecordingSubscriber();
            Subscriber subscriber = store.subscribe(store.epoch() + "-" + mark, replay);
            try {
                // The heartbeat that follows the replay says all of it has arrived.
                Eventually.await("the replay", () -> replay.heartbeats() > 0);
                List<Event> events = replay.events();
                mark += events.size();
                return events.stream().map(Running::described).toList();
            } finally {
                subscriber.close();
            }
        }

        private static String described(Event event) {
            assertThat(event.type()).as("a replay, not a snapshot").isIn(EventType.STATE, EventType.OCCURRENCE);
            return (event.type() == EventType.STATE ? "state " : "changed ") + event.resource();
        }

        LibraryState home() {
            return (LibraryState) store.get(LibraryKinds.HOME).reported();
        }

        List<String> served() {
            return context.getBean(LibraryService.class).catalogue().entries().stream()
                .map(CatalogueBody.CatalogueEntry::key).toList();
        }

        Object entry(String key) {
            return store.get(LibraryKinds.entry(ResourceKey.of(key))).reported();
        }

        List<String> reasons() {
            return home().problems().stream().map(ListProblem::reason).toList();
        }

        @Override
        public void close() {
            context.close();
        }
    }

    // A new resource is published twice, as in every service: its registration, with nothing reported, then its state.
    private static final List<String> LOADED = List.of("state entries/calm", "state entries/calm",
        "state entries/dinner", "state entries/dinner", "state library/home", "changed library/home");

    private Running running() {
        return new Running(file());
    }

    private Running loaded() throws IOException {
        save(MusicFiles.GOOD);
        Running app = running();
        app.sent();
        app.settle();
        assertThat(app.sent()).containsExactlyElementsOf(LOADED);
        assertThat(app.home().list()).isEqualTo("ok");
        return app;
    }

    @Test
    void aReplacedFileIsOneStateEventPerChangeAndARemovedEntryIsGone() throws IOException {
        try (Running app = loaded()) {
            Path next = Files.writeString(directory.resolve("next"), MusicFiles.CALM_ONLY);
            Files.move(next, file(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);

            app.settle();

            assertThat(app.sent()).containsExactly("state entries/dinner", "state library/home",
                "changed library/home");
            assertThat(app.entry("dinner")).isInstanceOf(GoneState.class);
            assertThat(app.served()).containsExactly("calm");
            app.settle();
            assertThat(app.sent()).isEmpty();
        }
        try (Running restarted = running()) {
            restarted.settle();
            assertThat(restarted.home().list()).isEqualTo("ok");
            assertThat(restarted.served()).containsExactly("calm");
        }
    }

    @Test
    void anotherItemUnderAKeyIsThatEntrysStateAndACatalogueChange() throws IOException {
        try (Running app = loaded()) {
            save(MusicFiles.GOOD.replace("global_svc_374", "global_svc_375"));

            app.settle();

            // library/home has the same status, problems and count, so it says nothing.
            assertThat(app.sent()).containsExactly("state entries/calm", "changed library/home");
            assertThat(((EntryState) app.entry("calm")).item().id()).isEqualTo("global_svc_375");
        }
    }

    @Test
    void anEditedNameOrShuffleIsThatEntrysStateAndACatalogueChange() throws IOException {
        try (Running app = loaded()) {
            save(MusicFiles.GOOD.replace("name: Calm", "name: Calmer"));
            app.settle();
            assertThat(app.sent()).containsExactly("state entries/calm", "changed library/home");
            assertThat(((EntryState) app.entry("calm")).name()).isEqualTo("Calmer");

            save(MusicFiles.GOOD.replace("name: Calm", "name: Calmer").replace("shuffle: true", "shuffle: false"));
            app.settle();
            assertThat(app.sent()).containsExactly("state entries/dinner", "changed library/home");
            assertThat(((EntryState) app.entry("dinner")).shuffle()).isFalse();
        }
    }

    @Test
    void aReorderedListIsACatalogueChangeAndNoState() throws IOException {
        try (Running app = loaded()) {
            String[] lines = MusicFiles.GOOD.split("\n");
            save(String.join("\n", lines[0], lines[2], lines[1]) + "\n");

            app.settle();

            assertThat(app.sent()).containsExactly("changed library/home");
            assertThat(app.served()).containsExactly("dinner", "calm");
        }
    }

    @Test
    void anEntryRemovedByTheFileThatPutsAStaleListRightIsGoneThenTheStatusThenTheCatalogue() throws IOException {
        try (Running app = loaded()) {
            save("entries: {");
            app.settle();
            app.sent();

            save(MusicFiles.CALM_ONLY);
            app.settle();

            assertThat(app.sent()).containsExactly("state entries/dinner", "state library/home",
                "changed library/home");
            assertThat(app.entry("dinner")).isInstanceOf(GoneState.class);
            assertThat(app.home().list()).isEqualTo("ok");
        }
    }

    /** A wrong file while running: stale, the last good list, nothing gone; after a restart, incomplete. */
    private void brokenBy(String text, String reason, List<String> servedAfterRestart) throws IOException {
        try (Running app = loaded()) {
            if (text == null) {
                Files.delete(file());
            } else {
                save(text);
            }

            app.settle();

            assertThat(app.home().list()).isEqualTo("stale");
            assertThat(app.reasons()).containsExactly(reason);
            assertThat(app.served()).containsExactly("calm", "dinner");
            assertThat(app.entry("calm")).isInstanceOf(EntryState.class);
            assertThat(app.entry("dinner")).isInstanceOf(EntryState.class);
            assertThat(app.sent()).containsExactly("state library/home");
            app.settle();
            assertThat(app.sent()).isEmpty();
        }
        try (Running restarted = running()) {
            restarted.settle();
            assertThat(restarted.home().list()).isEqualTo("incomplete");
            assertThat(restarted.reasons()).containsExactly(reason);
            assertThat(restarted.served()).isEqualTo(servedAfterRestart);
        }
    }

    @Test
    void aBrokenFile() throws IOException {
        brokenBy("entries: {", "not-yaml", List.of());
    }

    @Test
    void aFileWithOneWrongEntry() throws IOException {
        brokenBy(MusicFiles.ONE_WRONG, "item-or-link", List.of("calm"));
    }

    @Test
    void anEmptiedFile() throws IOException {
        brokenBy("", "empty", List.of());
    }

    @Test
    void aDeletedFile() throws IOException {
        brokenBy(null, "missing", List.of());
    }

    @Test
    void aFileThatIsPutBackIsOkAgainWithoutLosingAnEntry() throws IOException {
        try (Running app = loaded()) {
            Files.delete(file());
            app.settle();
            app.sent();

            save(MusicFiles.GOOD);
            app.settle();

            assertThat(app.home().list()).isEqualTo("ok");
            assertThat(app.sent()).containsExactly("state library/home");
        }
    }

    @Test
    void aHalfSavedFileIsNotTakenUntilItHasStoodStill() throws IOException {
        try (Running app = loaded()) {
            // Cut after the first entry: valid YAML that would drop an entry if it were taken at once.
            save(MusicFiles.CALM_ONLY);
            app.reads(1);
            save(MusicFiles.GOOD);
            app.reads(1);

            assertThat(app.sent()).isEmpty();
            assertThat(app.served()).containsExactly("calm", "dinner");
        }
    }

    @Test
    void theEmptyListTakesEverythingOutAndSurvivesARestart() throws IOException {
        try (Running app = loaded()) {
            save("entries: {}\n");

            app.settle();

            assertThat(app.home().list()).isEqualTo("ok");
            assertThat(app.entry("calm")).isInstanceOf(GoneState.class);
            assertThat(app.entry("dinner")).isInstanceOf(GoneState.class);
        }
        try (Running restarted = running()) {
            restarted.settle();
            assertThat(restarted.home().list()).isEqualTo("ok");
            assertThat(restarted.served()).isEmpty();
        }
    }

    @Test
    void beforeTheSecondReadAStartedServiceSaysItIsIncompleteAndServesNothing() throws IOException {
        save(MusicFiles.GOOD);
        try (Running app = running()) {
            app.reads(0);
            app.scheduler.advance(Duration.ZERO);

            assertThat(app.home().list()).isEqualTo("incomplete");
            assertThat(app.home().problems()).isEmpty();
            assertThat(app.served()).isEmpty();
        }
    }

    @Test
    void theServiceStaysHealthyWithAWrongFile() throws IOException {
        save("entries: {");
        try (Running app = running()) {
            app.reads(1_000);

            assertThat(app.context.getBean(org.gregochr.home.platform.core.liveness.LivenessRegistry.class)
                .evaluate().healthy()).isTrue();
        }
    }
}
