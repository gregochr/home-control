package org.gregochr.home.music.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Every reason the file, or an entry of it, is refused, with its line, and what is kept. */
class ListParserTest {

    private static List<String> reasons(ParsedList parsed) {
        return parsed.problems().stream().map(ListProblem::reason).toList();
    }

    private static List<String> keys(ParsedList parsed) {
        return parsed.entries().stream().map(entry -> entry.key().value()).toList();
    }

    @Test
    void aRightFileGivesItsEntriesInOrderWithTheLinkTurnedIntoAnItem() {
        ParsedList parsed = Lists.parse(Lists.GOOD);

        assertThat(parsed.right()).isTrue();
        assertThat(parsed.entries()).containsExactly(
            new Entry(ResourceKey.of("calm"), "Calm", new MusicItem(MusicItem.Provider.GLOBAL_PLAYER,
                MusicItem.Type.STATION, "global_svc_374"), null),
            new Entry(ResourceKey.of("dinner"), "Dinner", new MusicItem(MusicItem.Provider.APPLE_MUSIC,
                MusicItem.Type.PLAYLIST, Lists.PLAYLIST), true));
    }

    @Test
    void aNumberIsKeptAsItsTextAndShuffleMayBeFalse() {
        ParsedList parsed = Lists.parse("""
            entries:
              album: { name: 1999, item: { provider: apple-music, type: album, id: 1440857781 }, shuffle: False }
            """);

        assertThat(parsed.entries()).extracting(Entry::name, entry -> entry.item().id(), Entry::shuffle)
            .containsExactly(tuple("1999", "1440857781", false));
    }

    @Test
    void anEmptyListIsRight() {
        assertThat(Lists.parse(Lists.EMPTY_LIST)).isEqualTo(new ParsedList(List.of(), List.of()));
    }

    @Test
    void aNameIsCleanedAndCut() {
        ParsedList parsed = Lists.parse("entries:\n  a: { name: \"  Ev$(il\\t \", item: "
            + "{ provider: apple-music, type: track, id: 1 } }\n  b: { name: " + "x".repeat(150)
            + ", item: { provider: apple-music, type: track, id: 1 } }\n");

        assertThat(parsed.entries()).extracting(Entry::name).containsExactly("Evil", "x".repeat(100));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        ''|empty
        '# only a comment'|empty
        '{}'|no-entries
        'a list'|no-entries
        '- a'|no-entries
        'other: 1'|unknown-key,no-entries
        'entries:'|no-entries
        'entries: 3'|entries-not-a-map
        'entries: []'|entries-not-a-map
        'entries: {'|not-yaml
        'entries: *nothing'|alias
        'a: &x 1
        entries: *x'|alias
        'entries: {}
        ---
        entries: {}'|multiple-documents
        'entries: {a: {b: {c: {d: {e: {f: {g: {h: {i: {j: {}}}}}}}}}}}}'|too-deep
        """)
    void aWrongFileIsRefused(String text, String expected) {
        ParsedList parsed = Lists.parse(text == null ? "" : text);

        assertThat(reasons(parsed)).containsExactly(expected.split(","));
        assertThat(parsed.entries()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        'alias'|'entries:
          a: *x'|2
        'multiple-documents'|'entries: {}
        ---
        entries: {}'|2
        'too-deep'|'entries:
          a: {b: {c: {d: {e: {f: {g: {h: {i: {j: {}}}}}}}}}}'|2
        """)
    void whatIsRefusedBeforeComposingHasItsLine(String reason, String text, int line) {
        assertThat(Lists.parse(text).problems()).containsExactly(new ListProblem(line, null, reason));
    }

    @Test
    void shuffleIsTrueOrFalseInAnyCase() {
        ParsedList parsed = Lists.parse("""
            entries:
              a: { name: A, item: { provider: apple-music, type: album, id: 1 }, shuffle: TRUE }
              b: { name: B, item: { provider: apple-music, type: album, id: 2 }, shuffle: false }
              c: { name: C, item: { provider: apple-music, type: album, id: 3 } }
            """);

        assertThat(parsed.entries()).extracting(Entry::shuffle).containsExactly(true, false, null);
    }

    @Test
    void aNameOrShuffleThatIsNoScalarIsAMistakeOnItsOwnLine() {
        ParsedList parsed = Lists.parse("""
            entries:
              k:
                item: { provider: apple-music, type: track, id: 1 }
                name: ""
                shuffle: [true]
            """);

        assertThat(parsed.problems()).extracting(ListProblem::reason, ListProblem::line)
            .containsExactly(tuple("no-name", 4), tuple("bad-shuffle", 5));
    }

    @Test
    void nestingOfExactlyTenIsAllowed() {
        ParsedList parsed = Lists.parse("entries: {a: {b: {c: {d: {e: {f: {g: {h: {}}}}}}}}}}");

        assertThat(reasons(parsed)).doesNotContain("too-deep").isNotEmpty();
    }

    @Test
    void bytesThatAreNotUtf8AreRefusedAndAByteOrderMarkIsNot() {
        assertThat(reasons(ListParser.parse(new byte[] {(byte) 0xC3, (byte) 0x28}))).containsExactly("not-utf8");
        assertThat(Lists.parse("\uFEFF" + Lists.EMPTY_LIST).right()).isTrue();
    }

    @Test
    void aCharacterYamlDoesNotAllowIsNotYaml() {
        ParsedList parsed = ListParser.parse(new byte[] {'a', ':', ' ', 0x07});

        assertThat(parsed.problems()).containsExactly(new ListProblem(null, null, "not-yaml"));
    }

    @Test
    void anEscapeBeyondUnicodeIsNotYaml() {
        for (String escape : new String[] {"\\UFFFFFFFF", "\\U00110000"}) {
            assertThat(reasons(Lists.parse("entries:\n  k: { name: \"" + escape + "\" }\n"))).as(escape)
                .containsExactly("not-yaml");
        }
    }

    @Test
    void aSyntaxErrorHasItsLine() {
        ParsedList parsed = Lists.parse("entries:\n  a: { name: A\n  b: 1\n");

        assertThat(parsed.problems()).extracting(ListProblem::reason, ListProblem::line).containsExactly(
            tuple("not-yaml", 3));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        'k: 3'|not-a-map
        'k: { item: { provider: apple-music, type: track, id: 1 } }'|no-name
        'k: { name: ~, item: { provider: apple-music, type: track, id: 1 } }'|no-name
        'k: { name: "  ", item: { provider: apple-music, type: track, id: 1 } }'|no-name
        'k: { name: [a], item: { provider: apple-music, type: track, id: 1 } }'|no-name
        'k: { name: A }'|item-or-link
        'k: { name: A, item: { provider: apple-music, type: track, id: 1 }, link: "x" }'|item-or-link
        'k: { name: A, item: 3 }'|not-a-map
        'k: { name: A, item: { type: track, id: 1 } }'|unknown-provider
        'k: { name: A, item: { provider: spotify, type: track, id: 1 } }'|unknown-provider
        'k: { name: A, item: { provider: apple-music, id: 1 } }'|unknown-type
        'k: { name: A, item: { provider: apple-music, type: podcast, id: 1 } }'|unknown-type
        'k: { name: A, item: { provider: apple-music, type: station, id: global_svc_1 } }'|unknown-type
        'k: { name: A, item: { provider: global-player, type: track, id: 1 } }'|unknown-type
        'k: { name: A, item: { provider: apple-music, type: track } }'|bad-id
        'k: { name: A, item: { provider: apple-music, type: track, id: abc } }'|bad-id
        'k: { name: A, item: { provider: global-player, type: station, id: global_svc_1234567 } }'|bad-id
        'k: { name: A, link: "https://example.invalid/x" }'|unsupported-link
        'k: { name: A, link: [a] }'|unsupported-link
        'k: { name: A, link: "https://music.apple.com/gb/playlist/x/nonsense" }'|unsupported-link
        'k: { name: A, item: { provider: apple-music, type: track, id: 1 }, shuffle: yes }'|bad-shuffle
        'k: { name: A, item: { provider: apple-music, type: track, id: 1 }, shuffle: "true" }'|bad-shuffle
        'k: { name: A, item: { provider: apple-music, type: track, id: 1 }, shuffle: !!bool yes }'|bad-shuffle
        'k: { name: A, item: { provider: apple-music, type: track, id: 1 }, shuffle: ~ }'|bad-shuffle
        'k: { name: A, item: { provider: apple-music, type: track, id: 1 }, volume: 3 }'|unknown-key
        'k: { name: A, name: B, item: { provider: apple-music, type: track, id: 1 } }'|repeated-key
        'k: { name: A, item: { provider: apple-music, type: track, id: 1, extra: 1 } }'|unknown-key
        'k: { name: A, item: { provider: apple-music, type: track, id: 1, id: 2 } }'|repeated-key
        'k: { [a]: 1, name: A, item: { provider: apple-music, type: track, id: 1 } }'|unknown-key
        """)
    void aWrongEntryIsLeftOutAndTheRightOnesAreKept(String entry, String expected) {
        ParsedList parsed = Lists.parse(Lists.CALM_ONLY + "  " + entry + "\n");

        assertThat(parsed.problems()).extracting(ListProblem::reason, ListProblem::key, ListProblem::line)
            .containsExactly(tuple(expected, "k", 3));
        assertThat(keys(parsed)).containsExactly("calm");
    }

    @Test
    void anyShuffleOnAStationIsAMistake() {
        ParsedList parsed = Lists.parse(Lists.CALM_ONLY
            + "  k: { name: A, item: { provider: global-player, type: station, id: global_svc_1 },\n"
            + "      shuffle: false }\n");

        assertThat(parsed.problems()).containsExactly(new ListProblem(4, "k", "shuffle-on-station"));
        assertThat(keys(parsed)).containsExactly("calm");
    }

    @Test
    void anEntryWithSeveralMistakesReportsEachOfThem() {
        ParsedList parsed = Lists.parse("entries:\n  k:\n    item: { provider: apple-music, type: track, id: x }\n"
            + "    shuffle: maybe\n");

        assertThat(parsed.problems()).extracting(ListProblem::reason, ListProblem::line)
            .containsExactly(tuple("no-name", 2), tuple("bad-id", 3), tuple("bad-shuffle", 4));
    }

    @Test
    void aKeyThatIsNotAResourceKeyIsReportedWithoutItsText() {
        ParsedList parsed = Lists.parse(Lists.CALM_ONLY + "  Bad Key: { name: A }\n");

        assertThat(parsed.problems()).containsExactly(new ListProblem(3, null, "bad-key"));
        assertThat(keys(parsed)).containsExactly("calm");
    }

    @Test
    void aRepeatedKeyIsReportedAndNoneOfItsEntriesIsKept() {
        ParsedList parsed = Lists.parse("entries:\n"
            + "  k: { name: A, item: { provider: apple-music, type: track, id: 1 } }\n"
            + "  j: { name: J, item: { provider: apple-music, type: track, id: 3 } }\n"
            + "  k: { name: B, item: { provider: apple-music, type: track, id: 2 } }\n");

        assertThat(parsed.problems()).containsExactly(new ListProblem(4, "k", "repeated-key"));
        assertThat(keys(parsed)).containsExactly("j");
    }

    @Test
    void aRepeatedEntriesKeyAndAnUnknownTopLevelKeyMakeTheFileWrongAndKeepTheEntries() {
        ParsedList parsed = Lists.parse(Lists.CALM_ONLY + "entries: {}\nextra: 1\n");

        assertThat(reasons(parsed)).containsExactly("repeated-key", "unknown-key");
        assertThat(keys(parsed)).containsExactly("calm");
    }

    private static String entries(int count) {
        return "entries:\n" + IntStream.range(0, count)
            .mapToObj(i -> "  k" + i + ": { name: A, item: { provider: apple-music, type: track, id: 1 } }")
            .collect(Collectors.joining("\n"));
    }

    @Test
    void twoHundredEntriesAreAllowed() {
        ParsedList parsed = Lists.parse(entries(200));

        assertThat(parsed.right()).isTrue();
        assertThat(parsed.entries()).hasSize(200);
    }

    @Test
    void theTwoHundredAndFirstIsRefusedAndTheRestKept() {
        ParsedList parsed = Lists.parse(entries(202));

        assertThat(parsed.problems()).containsExactly(new ListProblem(202, null, "too-many-entries"));
        assertThat(parsed.entries()).hasSize(200);
    }

    @Test
    void atMostFiftyProblemsAreListed() {
        String text = "entries:\n" + IntStream.range(0, 80).mapToObj(i -> "  k" + i + ": 1")
            .collect(Collectors.joining("\n"));

        assertThat(Lists.parse(text).problems()).hasSize(50);
    }

    @Test
    void noProblemEverCarriesTheFilesText() {
        ParsedList parsed = ListParser.parse(("entries:\n  k: { name: SECRETNAME, link: \"SECRETLINK\" }\n"
            + "  SECRETKEY!: 1\n  j: { SECRETFIELD: 1 }\n").getBytes(StandardCharsets.UTF_8));

        assertThat(parsed.problems().toString()).doesNotContain("SECRET");
    }
}
