package org.gregochr.home.music.library;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.gregochr.home.music.provider.AppleMusicProvider;
import org.gregochr.home.music.provider.GlobalPlayerProvider;
import org.gregochr.home.music.provider.MusicProvider;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.naming.DeviceIds;
import org.gregochr.home.platform.core.state.GoneState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import ch.qos.logback.classic.Level;

/** What is served after each settled reading, and in what order it is published. */
class LibraryServiceTest {

    private static final String CHANGED = "occurrence library/home {name=catalogue-changed}";

    private final RecordingReports reports = new RecordingReports();
    private final StubNames names = new StubNames();
    private final LibraryService service = new LibraryService(
        List.of(new AppleMusicProvider(false), new GlobalPlayerProvider()), reports, names);

    @BeforeEach
    void start() {
        service.start();
    }

    private void take(String text) {
        service.accept(Lists.read(text));
    }

    private void takeMissing() {
        service.accept(FileRead.failed(ProblemReason.MISSING));
    }

    private List<String> served() {
        return service.catalogue().entries().stream().map(CatalogueBody.CatalogueEntry::key).toList();
    }

    @Test
    void beforeAnyReadingTheListIsIncompleteAndEmpty() {
        assertThat(reports.calls).containsExactly("register library/home", "report library/home");
        assertThat(reports.home()).isEqualTo(new LibraryState(DeviceIds.of("library:", "home"), true, "incomplete",
            List.of(), 0));
        assertThat(served()).isEmpty();
    }

    @Test
    void theFirstRightFileIsRegisteredThenReportedThenAnnounced() {
        reports.calls.clear();

        take(Lists.GOOD);

        assertThat(reports.calls).containsExactly("register entries/calm", "report entries/calm",
            "register entries/dinner", "report entries/dinner", "report library/home", CHANGED);
        assertThat(reports.home().list()).isEqualTo("ok");
        assertThat(reports.home().entries()).isEqualTo(2);
        assertThat(reports.states.get("entries/dinner")).isEqualTo(new EntryState(
            DeviceIds.of("entry:", "dinner"), true, "Dinner",
            new ItemBody("apple-music", "playlist", Lists.PLAYLIST), true, null, null));
        assertThat(service.entry(ResourceKey.of("calm"))).isPresent();
        assertThat(service.entry(ResourceKey.of("nothing"))).isEmpty();
    }

    @Test
    void theCatalogueHasTheEntriesAndWhatEachProviderCanSearch() {
        take(Lists.CALM_ONLY);

        assertThat(service.catalogue().entries()).containsExactly(new CatalogueBody.CatalogueEntry("calm",
            DeviceIds.of("entry:", "calm"), "Calm", new ItemBody("global-player", "station", "global_svc_374"), null,
            null, null));
        assertThat(service.catalogue().providers()).containsExactly(
            new CatalogueBody.CatalogueProvider("apple-music", List.of("playlist", "album", "track"), List.of()),
            new CatalogueBody.CatalogueProvider("global-player", List.of("station"), List.of()));
    }

    @Test
    void theCatalogueSaysWhatCanBeSearchedWhenAppleIsAsked() {
        LibraryService asking = new LibraryService(List.of(new AppleMusicProvider(true)), reports, names);

        assertThat(asking.catalogue().providers()).containsExactly(new CatalogueBody.CatalogueProvider("apple-music",
            List.of("playlist", "album", "track"), List.of("album", "track")));
    }

    @Test
    void theCatalogueSaysWhatAProviderCanSearch() {
        MusicProvider searching = new MusicProvider() {
            @Override
            public MusicItem.Provider provider() {
                return MusicItem.Provider.APPLE_MUSIC;
            }

            @Override
            public List<MusicItem.Type> types() {
                return List.of(MusicItem.Type.ALBUM);
            }

            @Override
            public List<MusicItem.Type> searches() {
                return List.of(MusicItem.Type.ALBUM);
            }
        };

        LibraryService offering = new LibraryService(List.of(searching), new RecordingReports(), new StubNames());

        assertThat(offering.catalogue().providers())
            .containsExactly(new CatalogueBody.CatalogueProvider("apple-music", List.of("album"), List.of("album")));
    }

    @Test
    void theRecordsSayWhichTheyAre() {
        take(Lists.CALM_ONLY);
        CatalogueBody.CatalogueEntry listed = service.catalogue().entries().get(0);

        assertThat(listed).hasToString("CatalogueEntry[calm]");
        assertThat(listed.item()).hasToString("ItemBody[global-player:station]");
        assertThat(service.entry(ResourceKey.of("calm")).orElseThrow()).hasToString("Entry[calm]");
        assertThat(reports.states.get("entries/calm"))
            .hasToString("EntryState[" + DeviceIds.of("entry:", "calm") + "]");
    }

    @Test
    void anIncompleteListThatChangesWithTheSameProblemsIsNotWarnedOfTwice() {
        try (Logs logs = new Logs(LibraryService.class)) {
            take(tracks("a") + WRONG);
            take(tracks("b") + WRONG);

            assertThat(served()).containsExactly("b", "a");
            assertThat(logs.at(Level.WARN)).hasSize(1);
        }
    }

    @Test
    void anEntryLeftOutOfARightFileIsGoneAndOneThatReturnsReusesItsRegistration() {
        take(Lists.GOOD);
        reports.calls.clear();

        take(Lists.CALM_ONLY);

        assertThat(reports.states.get("entries/dinner"))
            .isEqualTo(GoneState.of(DeviceIds.of("entry:", "dinner")));
        assertThat(served()).containsExactly("calm");
        assertThat(reports.calls).containsExactly("report entries/calm", "report entries/dinner",
            "report library/home", CHANGED);
        reports.calls.clear();

        take(Lists.GOOD);

        assertThat(reports.calls).doesNotContain("register entries/dinner");
        assertThat(reports.states.get("entries/dinner")).isInstanceOf(EntryState.class);
    }

    @Test
    void anEmptyListTakesEveryEntryOut() {
        take(Lists.GOOD);

        take(Lists.EMPTY_LIST);

        assertThat(reports.home().list()).isEqualTo("ok");
        assertThat(served()).isEmpty();
        assertThat(reports.states.get("entries/calm")).isInstanceOf(GoneState.class);
        assertThat(reports.states.get("entries/dinner")).isInstanceOf(GoneState.class);
    }

    @Test
    void anyWrongFileAfterARightOneLeavesTheLastGoodList() {
        take(Lists.GOOD);
        for (String wrong : List.of("", "entries: {", "nothing: 1", Lists.ONE_RIGHT_ONE_WRONG,
            "entries:\n  calm: {name: A}\n  calm: {name: B}\n")) {
            take(wrong);

            assertThat(reports.home().list()).as(wrong).isEqualTo("stale");
            assertThat(reports.home().problems()).as(wrong).isNotEmpty();
            assertThat(served()).as(wrong).containsExactly("calm", "dinner");
            assertThat(reports.states.get("entries/dinner")).as(wrong).isInstanceOf(EntryState.class);
        }
        takeMissing();

        assertThat(reports.home().problems()).containsExactly(new ListProblem(null, null, "missing"));
        assertThat(served()).containsExactly("calm", "dinner");
        assertThat(reports.occurrences()).hasSize(1);
    }

    private static String tracks(String... keys) {
        StringBuilder text = new StringBuilder("entries:\n");
        for (String key : keys) {
            text.append("  ").append(key)
                .append(": { name: N, item: { provider: apple-music, type: track, id: 1 } }\n");
        }
        return text.toString();
    }

    private static final String WRONG = "  wrong: { name: Wrong }\n";

    @Test
    void aMissingFileAtTheStartThenAFileWithOneWrongEntryServesTheOthers() {
        takeMissing();
        assertThat(served()).isEmpty();
        String[] keys = IntStream.range(0, 11).mapToObj(i -> "k" + i).toArray(String[]::new);

        take(tracks(keys) + WRONG);

        assertThat(reports.home().list()).isEqualTo("incomplete");
        assertThat(reports.home().entries()).isEqualTo(11);
        assertThat(served()).containsExactly(keys);
    }

    @Test
    void whileIncompleteTheLatestRightEntriesAreServedAndNothingIsLost() {
        take(tracks("a", "b") + WRONG);
        assertThat(served()).containsExactly("a", "b");

        // b is now wrong, a has a new name, c is new.
        take("""
            entries:
              c: { name: C, item: { provider: apple-music, type: track, id: 1 } }
              a: { name: New, item: { provider: apple-music, type: track, id: 1 } }
              b: { name: B }
            """);

        assertThat(reports.home().list()).isEqualTo("incomplete");
        assertThat(served()).containsExactly("c", "a", "b");
        assertThat(((EntryState) reports.states.get("entries/a")).name()).isEqualTo("New");
        assertThat(((EntryState) reports.states.get("entries/b")).name()).isEqualTo("N");
        assertThat(reports.states.values()).noneMatch(GoneState.class::isInstance);
        for (FileRead unusable : List.of(FileRead.failed(ProblemReason.MISSING),
                FileRead.failed(ProblemReason.UNREADABLE), Lists.read("entries: {"))) {
            service.accept(unusable);

            assertThat(reports.home().list()).isEqualTo("incomplete");
            assertThat(served()).containsExactly("c", "a", "b");
        }
        assertThat(reports.states.values()).noneMatch(GoneState.class::isInstance);
    }

    @Test
    void whileIncompleteNoMoreThanTwoHundredAreEverServed() {
        take(tracks(IntStream.range(0, 199).mapToObj(i -> "k" + i).toArray(String[]::new)) + WRONG);

        take(tracks("new1", "new2", "k5") + WRONG);

        assertThat(served()).hasSize(200).startsWith("new1", "k5").doesNotContain("new2").contains("k198");
        assertThat(reports.home().entries()).isEqualTo(200);
    }

    @Test
    void anIncompleteListBecomesOkAndOnlyThenTakesAnEntryOut() {
        take(Lists.ONE_RIGHT_ONE_WRONG);

        take(Lists.GOOD);

        assertThat(reports.home().list()).isEqualTo("ok");
        assertThat(reports.home().problems()).isEmpty();
        assertThat(served()).containsExactly("calm", "dinner");

        take(Lists.ONE_RIGHT_ONE_WRONG);
        assertThat(reports.home().list()).isEqualTo("stale");
    }

    @Test
    void aReadingThatChangesNothingPublishesNothing() {
        take(Lists.GOOD);
        reports.calls.clear();

        take(Lists.GOOD + "# a comment\n");

        assertThat(reports.calls).isEmpty();
    }

    @Test
    void aFileThatIsPutRightAgainIsOkWithoutAnnouncingACatalogueThatDidNotChange() {
        take(Lists.GOOD);
        take("entries: {");
        reports.calls.clear();

        take(Lists.GOOD);

        assertThat(reports.home().list()).isEqualTo("ok");
        assertThat(reports.occurrences()).isEmpty();
    }

    @Test
    void anEscapeSnakeYamlCannotReadMakesTheListStaleWithOneWarningAndNoneOfItsText() {
        take(Lists.GOOD);
        try (Logs logs = new Logs(LibraryService.class)) {
            String broken = "entries:\n  k: { name: \"SECRET\\UFFFFFFFF\" }\n";

            take(broken);
            take(broken);

            assertThat(reports.home().list()).isEqualTo("stale");
            assertThat(reports.home().problems()).containsExactly(new ListProblem(null, null, "not-yaml"));
            assertThat(served()).containsExactly("calm", "dinner");
            assertThat(logs.at(Level.WARN)).singleElement(as(STRING)).doesNotContain("SECRET", "FFFF");
            assertThat(logs.at(Level.ERROR)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"report entries/calm", "report entries/dinner", "report library/home", "occurrence"})
    void aPublicationThatStoppedPartWayIsMadeAgainWhole(String step) {
        take(Lists.GOOD);
        reports.calls.clear();
        reports.failOn = step;
        assertThatIllegalStateException().isThrownBy(() -> take(Lists.CALM_ONLY));
        reports.calls.clear();

        take(Lists.CALM_ONLY);

        assertThat(reports.calls).containsExactly("report entries/calm", "report entries/dinner",
            "report library/home", CHANGED);
        assertThat(reports.states.get("entries/dinner")).isInstanceOf(GoneState.class);
        assertThat(reports.home().entries()).isEqualTo(1);
        reports.calls.clear();
        take(Lists.CALM_ONLY);
        assertThat(reports.calls).isEmpty();
    }

    @Test
    void aPublicationThatStoppedPartWayIsMadeAgainEvenIfTheFileWentBack() {
        take(Lists.CALM_ONLY);
        reports.failOn = "report library/home";
        assertThatIllegalStateException().isThrownBy(() -> take(Lists.GOOD));
        reports.calls.clear();

        take(Lists.CALM_ONLY);

        assertThat(reports.states.get("entries/dinner")).isInstanceOf(GoneState.class);
        assertThat(reports.occurrences()).containsExactly(CHANGED);
    }

    @Test
    void theCatalogueChangesAfterTheLiveStatesAndBeforeTheGoneOnes() {
        take(Lists.GOOD);
        Map<String, List<String>> servedAt = new LinkedHashMap<>();
        reports.onCall = call -> servedAt.put(call, served());

        take(Lists.CALM_ONLY.replace("calm:", "other:"));

        List<String> old = List.of("calm", "dinner");
        List<String> now = List.of("other");
        assertThat(servedAt).containsExactly(entry("register entries/other", old), entry("report entries/other", old),
            entry("report entries/calm", now), entry("report entries/dinner", now),
            entry("report library/home", now), entry(CHANGED, now));
    }

    @Test
    void aNameHasNoSurrogateWithoutItsPair() {
        take("entries:\n  k: { name: \"A\\ud83dB\\ude00 \\ud83d\\ude00\", item: "
            + "{ provider: apple-music, type: track, id: 1 } }\n");

        assertThat(((EntryState) reports.states.get("entries/k")).name()).isEqualTo("AB " + "\ud83d\ude00");
    }

    @Test
    void noRecordShowsAnItemsId() {
        take(Lists.GOOD);
        CatalogueBody body = service.catalogue();

        assertThat(body.entries().toString() + reports.states.values()
            + service.entry(ResourceKey.of("dinner")).orElseThrow()
            + body.entries().get(1).item()).doesNotContain(Lists.PLAYLIST);
    }

    @Test
    void aGoodListThatFailedToPublishHasNotCountedAsOne() {
        RecordingReports broken = new RecordingReports();
        LibraryService first = new LibraryService(List.of(), broken, names);
        broken.failOn = "report entries/";

        assertThatIllegalStateException().isThrownBy(() -> first.accept(Lists.read(Lists.GOOD)));
        first.accept(Lists.read("entries: {"));

        assertThat(broken.home().list()).isEqualTo("incomplete");
    }

    @Test
    void aWrongFileIsOneWarningPerChangeAndNeverItsText() {
        try (Logs logs = new Logs(LibraryService.class)) {
            take(Lists.GOOD);
            take("entries:\n  SECRET key: 1\n");
            take("entries:\n  SECRET key: 1\n# again\n");
            take("entries:\n  SECRET key: 1\n  x: 1\n");

            assertThat(logs.at(Level.WARN)).hasSize(2)
                .allSatisfy(line -> assertThat(line).doesNotContain("SECRET", Lists.PLAYLIST));
            assertThat(logs.at(Level.INFO)).containsExactly("The list is ok entries=2");
        }
    }

    private static final String WITH_ALBUM = """
        entries:
          calm: { name: Calm, item: { provider: global-player, type: station, id: global_svc_374 } }
          album: { name: Album, item: { provider: apple-music, type: album, id: 7 } }
        """;

    private static final MusicItem ALBUM = new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "7");

    @Test
    void whatIsServedIsWhatTheNamesAreAskedAbout() {
        take(WITH_ALBUM);

        assertThat(names.wanted).last().satisfies(items -> assertThat(items).contains(ALBUM).hasSize(2));
    }

    @Test
    void anArtistIsUnknownUntilItHasBeenLookedUp() {
        take(WITH_ALBUM);

        assertThat(((EntryState) reports.states.get("entries/album")).unknown().names()).containsExactly("artist");
    }

    @Test
    void aNameAlreadyKnownIsPublishedWithItsEntry() {
        names.artists.put(ALBUM, "Ann");

        take(WITH_ALBUM);

        assertThat(((EntryState) reports.states.get("entries/album")).artist()).isEqualTo("Ann");
        assertThat(service.catalogue().entries().get(1).artist()).isEqualTo("Ann");
        reports.calls.clear();
        service.namesChanged();
        assertThat(reports.calls).isEmpty();
    }

    @Test
    void aNameThatArrivesChangesItsEntryAndTheCatalogueButNotTheListsStatus() {
        take(WITH_ALBUM);
        reports.calls.clear();
        names.artists.put(ALBUM, "Ann");

        service.namesChanged();

        assertThat(reports.calls).containsExactly("report entries/album", CHANGED);
        assertThat(((EntryState) reports.states.get("entries/album")).artist()).isEqualTo("Ann");
        assertThat(service.catalogue().entries().get(1).artist()).isEqualTo("Ann");
        reports.calls.clear();
        service.namesChanged();
        assertThat(reports.calls).isEmpty();
    }

    @Test
    void anArtistThatArrivesJustBeforeAReadingIsStillAnnounced() {
        take(WITH_ALBUM);
        names.artists.put(ALBUM, "Ann");
        reports.calls.clear();

        // A wrong file changes the status only, and publishes before the names are heard from.
        takeMissing();

        assertThat(reports.calls).contains(CHANGED);
        reports.calls.clear();
        service.namesChanged();
        assertThat(reports.calls).isEmpty();
        // Another change of status only: every entry is reported again, and no catalogue is announced.
        take("entries: [");
        assertThat(reports.calls).contains("report entries/album").doesNotContain(CHANGED);
    }

    @Test
    void anAnnouncementThatCouldNotBeSentIsSentTheNextTime() {
        take(WITH_ALBUM);
        names.artists.put(ALBUM, "Ann");
        reports.failOn = CHANGED;
        assertThatIllegalStateException().isThrownBy(service::namesChanged);
        reports.calls.clear();

        service.namesChanged();

        assertThat(reports.calls).containsExactly(CHANGED);
    }

    @Test
    void namesWaitForAPublicationThatStoppedPartWay() {
        take(Lists.CALM_ONLY);
        reports.failOn = "report entries/album";
        assertThatIllegalStateException().isThrownBy(() -> take(WITH_ALBUM));
        reports.calls.clear();
        names.artists.put(ALBUM, "Ann");

        service.namesChanged();

        assertThat(reports.calls).isEmpty();
    }
}
