package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class MusicQueryTest {

    private static final Predicate<String> NO_LINK = text -> false;
    private static final Predicate<String> ALL_LINKS = text -> text.startsWith("link:");

    private static MusicQuery parse(String q) {
        return MusicQuery.parse(null, null, q, null, NO_LINK);
    }

    @Test
    void anOpenedPageAsksForNothing() {
        MusicQuery query = MusicQuery.parse(null, null, null, null, NO_LINK);

        assertThat(query).isEqualTo(new MusicQuery("", "album", MusicQuery.Refusal.NONE, false));
        assertThat(query.searches()).isFalse();
    }

    @Test
    void aTermIsTrimmedAndSearchedForAsAlbumsByDefault() {
        MusicQuery query = parse("  some words  ");

        assertThat(query.term()).isEqualTo("some words");
        assertThat(query.type()).isEqualTo("album");
        assertThat(query.searches()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"album, album", "track, track"})
    void eachSearchableTypeIsKept(String type, String kept) {
        MusicQuery query = MusicQuery.parse("apple-music", type, "x", null, NO_LINK);

        assertThat(query.type()).isEqualTo(kept);
        assertThat(query.searches()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"playlist", "station", "", "Album"})
    void anyOtherTypeIsRefused(String type) {
        MusicQuery query = MusicQuery.parse(null, type, "x", null, NO_LINK);

        assertThat(query.refusal()).isEqualTo(MusicQuery.Refusal.BAD_TYPE);
        assertThat(query.searches()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"global-player", "", "Apple-Music"})
    void anyOtherProviderIsRefused(String provider) {
        assertThat(MusicQuery.parse(provider, null, "x", null, NO_LINK).refusal())
            .isEqualTo(MusicQuery.Refusal.BAD_PROVIDER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t"})
    void nothingButSpacesIsRefused(String q) {
        assertThat(parse(q).refusal()).isEqualTo(MusicQuery.Refusal.EMPTY_TERM);
    }

    @Test
    void aTermOfAHundredCharactersIsSearchedAndAHundredAndOneIsNot() {
        // Each of these is one code point of two chars, so a count of chars would refuse the hundred.
        String hundred = "\uD83C\uDFB5".repeat(100);

        assertThat(parse(hundred).searches()).isTrue();
        assertThat(parse(hundred + "a").refusal()).isEqualTo(MusicQuery.Refusal.BAD_TERM);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\nb", "a\u0000b", "a\tb", "a\u007Fb", "a\u0085b"})
    void aControlCharacterInsideTheTermIsRefused(String q) {
        assertThat(parse(q).refusal()).isEqualTo(MusicQuery.Refusal.BAD_TERM);
    }

    @Test
    void aShareLinkMayBeLongerThanATerm() {
        String link = "link:" + "a".repeat(500);

        assertThat(MusicQuery.parse(null, null, link, null, ALL_LINKS).searches()).isTrue();
        assertThat(MusicQuery.parse(null, null, link, null, NO_LINK).refusal())
            .isEqualTo(MusicQuery.Refusal.BAD_TERM);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"same-origin", "none"})
    void theOwnersOwnRequestIsSearched(String fetchSite) {
        assertThat(MusicQuery.parse(null, null, "x", fetchSite, NO_LINK).searches()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"cross-site", "same-site", "", "Same-Origin", "NONE", "same-origin,cross-site",
        "none, none", "same-origin ", "anything"})
    void anyOtherFetchSiteIsNotSearchedAndTheBoxKeepsTheTerm(String fetchSite) {
        MusicQuery query = MusicQuery.parse(null, null, "x", fetchSite, NO_LINK);

        assertThat(query.refusal()).isEqualTo(MusicQuery.Refusal.OTHER_SITE);
        assertThat(query.searches()).isFalse();
        assertThat(query.term()).isEqualTo("x");
    }

    @Test
    void aBadTermFromAnotherSiteSaysWhatIsWrongWithTheTerm() {
        assertThat(MusicQuery.parse(null, null, "", "cross-site", NO_LINK).refusal())
            .isEqualTo(MusicQuery.Refusal.EMPTY_TERM);
    }

    @Test
    void aQueryPrintsNothingOfItsTerm() {
        assertThat(parse("secret words").toString()).isEqualTo("MusicQuery[album, NONE]");
    }
}
