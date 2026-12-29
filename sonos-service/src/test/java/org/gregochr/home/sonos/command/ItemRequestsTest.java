package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.entry;

import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.Shuffle;
import org.gregochr.home.sonos.testing.Bodies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The body of a play of an item, and the share links it takes (docs/STEP-12.md sections 1 and 3). */
class ItemRequestsTest {

    private static final String PLAYLIST = "pl.00000000000000000000000000000000";
    private static final String APPLE = "https:" + "//music.apple.com/";

    private static ItemTarget target(String body) {
        return ItemRequests.target(Bodies.json(body));
    }

    private static String link(String link) {
        return "{\"link\":\"" + link + "\"}";
    }

    private static String item(String provider, String type, String id) {
        return "{\"item\":{\"provider\":\"" + provider + "\",\"type\":\"" + type + "\",\"id\":\"" + id + "\"}}";
    }

    private static Problem refused(String body) {
        CommandRejectedException refusal = catchThrowableOfType(CommandRejectedException.class, () -> target(body));
        assertThat(refusal).as("the body %s is refused", body).isNotNull();
        assertThat(refusal.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
        return refusal.problem();
    }

    private static MusicItem music(MusicItem.Type type, String id) {
        return new MusicItem(MusicItem.Provider.APPLE_MUSIC, type, id);
    }

    static Stream<Arguments> items() {
        return Stream.of(
            Arguments.of("playlist", PLAYLIST, MusicItem.Type.PLAYLIST),
            Arguments.of("album", "1", MusicItem.Type.ALBUM),
            Arguments.of("album", "1".repeat(20), MusicItem.Type.ALBUM),
            Arguments.of("track", "1234567890", MusicItem.Type.TRACK));
    }

    @ParameterizedTest
    @MethodSource("items")
    void anItemIsReadAsItIs(String type, String id, MusicItem.Type expected) {
        assertThat(target(item("apple-music", type, id)).item()).isEqualTo(music(expected, id));
    }

    static Stream<Arguments> badItems() {
        return Stream.of(
            Arguments.of("zz-provider", "album", "1", "unknown-provider", "zz-provider"),
            Arguments.of("APPLE-MUSIC", "album", "1", "unknown-provider", "APPLE-MUSIC"),
            Arguments.of("apple-music", "zz-type", "1", "unknown-type", "zz-type"),
            Arguments.of("apple-music", "Album", "1", "unknown-type", "Album"),
            Arguments.of("apple-music", "station", "global_svc_374", "unknown-type", "global_svc_374"),
            Arguments.of("global-player", "track", "4321", "unknown-type", "4321"),
            Arguments.of("global-player", "station", "s901", "invalid-id", "s901"),
            Arguments.of("apple-music", "track", "12zz", "invalid-id", "12zz"),
            Arguments.of("apple-music", "album", "99\\\"99", "invalid-id", "99\"99"),
            Arguments.of("apple-music", "album", "99<99", "invalid-id", "99<99"),
            Arguments.of("apple-music", "album", PLAYLIST, "invalid-id", PLAYLIST),
            Arguments.of("apple-music", "playlist", "87654321", "invalid-id", "87654321"));
    }

    @ParameterizedTest
    @MethodSource("badItems")
    void aBadItemHasAFixedReasonAndNothingOfItIsRepeated(String provider, String type, String id, String reason,
                                                         String bad) {
        Problem problem = refused(item(provider, type, id));

        assertThat(problem.extensions()).containsOnly(entry("reason", reason));
        assertThat(problem.detail()).doesNotContain(bad);
    }

    @Test
    void anEmptyIdIsAnInvalidId() {
        assertThat(refused(item("apple-music", "album", "")).extensions()).containsEntry("reason", "invalid-id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"item\":{}}", "{\"item\":{\"type\":\"album\",\"id\":\"1\"}}",
        "{\"item\":{\"provider\":1,\"type\":\"album\",\"id\":\"1\"}}"})
    void anItemWithNoProviderNamesThat(String body) {
        assertThat(refused(body).extensions()).containsEntry("reason", "unknown-provider");
    }

    @Test
    void anItemWithNoTypeOrNoStringIdNamesThat() {
        assertThat(refused("{\"item\":{\"provider\":\"apple-music\",\"id\":\"1\"}}").extensions())
            .containsEntry("reason", "unknown-type");
        assertThat(refused("{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":1}}").extensions())
            .containsEntry("reason", "invalid-id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"title\":\"A\"}", "{\"item\":null,\"link\":null}",
        "{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1\"},"
            + "\"link\":\"https:" + "//music.apple.com/gb/album/a/1\"}",
        "{\"item\":\"apple-music:album:1\"}", "[]"})
    void neitherBothNorAnItemThatIsNotAnObjectIsAccepted(String body) {
        assertThat(refused(body).extensions()).isEmpty();
    }

    @Test
    void anItemThatIsNotAnObjectIsToldSo() {
        assertThat(refused("{\"item\":\"apple-music:album:1\"}").detail()).contains("item must be an object");
    }

    @Test
    void aMissingBodyIsRefused() {
        CommandRejectedException refusal = catchThrowableOfType(CommandRejectedException.class,
            () -> ItemRequests.target(null));

        assertThat(refusal.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
    }

    @ParameterizedTest
    @CsvSource({"gb/album/a-name/111, ALBUM, 111", "gb/album/a-name/111?i=222, TRACK, 222"})
    void aShareLinkIsTurnedIntoItsItem(String path, MusicItem.Type type, String id) {
        assertThat(target(link(APPLE + path)).item()).isEqualTo(music(type, id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"gb/artist/a/1", "gb/album/a/1?i=2&i=3", "gb/album/1"})
    void anythingElseIsAnUnsupportedLink(String path) {
        Problem problem = refused(link(APPLE + path));

        assertThat(problem.extensions()).containsOnly(entry("reason", "unsupported-link"));
        assertThat(problem.detail()).doesNotContain(path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"gb/album/a/abc", "gb/album/a/111?i=", "gb/playlist/a/111"})
    void aLinkWhoseIdBreaksThePatternIsAnInvalidId(String path) {
        assertThat(refused(link(APPLE + path)).extensions()).containsEntry("reason", "invalid-id");
    }

    @Test
    void aLinkThatIsNotAStringOrIsNoLinkIsAnUnsupportedLink() {
        assertThat(refused("{\"link\":5}").extensions()).containsEntry("reason", "unsupported-link");
        assertThat(refused(link("not a link")).extensions()).containsEntry("reason", "unsupported-link");
    }

    @ParameterizedTest
    @CsvSource({"'', LEFT_ALONE", "',\"shuffle\":null', LEFT_ALONE", "',\"shuffle\":true', ON",
        "',\"shuffle\":false', OFF"})
    void shuffleIsOptionalAndTrueOrFalse(String field, Shuffle expected) {
        String body = "{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1\"}" + field + "}";

        assertThat(target(body).shuffle()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"true\"", "1", "0", "{}", "[]"})
    void aShuffleThatIsNotABooleanIsRefused(String value) {
        Problem problem = refused("{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1\"},"
            + "\"shuffle\":" + value + "}");

        assertThat(problem.extensions()).isEmpty();
        assertThat(problem.detail()).contains("shuffle");
    }

    @Test
    void aTitleIsOptionalAndCleanedAsAStreamsIs() {
        String body = "{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1\"},\"title\":";

        assertThat(target(item("apple-music", "album", "1")).title()).isEmpty();
        assertThat(target(body + "null}").title()).isEmpty();
        assertThat(target(body + "\" Din\\u0007ner \"}").title()).isEqualTo("Dinner");
        assertThat(target(body + "\"" + "a".repeat(201) + "\"}").title()).hasSize(200);
        assertThat(refused(body + "\"  \"}").extensions()).isEmpty();
        assertThat(refused(body + "5}").detail()).contains("string");
    }

    @Test
    void aStationKeepsItsTitleAndItsShuffleIsIgnored() {
        ItemTarget station = target("{\"item\":{\"provider\":\"global-player\",\"type\":\"station\","
            + "\"id\":\"global_svc_901\"},\"title\":\"Mine\",\"shuffle\":true}");

        assertThat(station.title()).isEqualTo("Mine");
        assertThat(station.shuffle()).isEqualTo(Shuffle.LEFT_ALONE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"global_svc_", "global_svc_1234567", "global_svc_1a", "1", "global_svc_1?sid=279"})
    void aStationsIdIsItsNumberAlone(String id) {
        assertThat(refused(item("global-player", "station", id)).extensions()).containsEntry("reason", "invalid-id");
    }
}
