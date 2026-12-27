package org.gregochr.home.platform.core.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** The item as a value: its id is checked before anything can be built from it, and is not shown. */
class MusicItemTest {

    private static final MusicItem.Provider APPLE = MusicItem.Provider.APPLE_MUSIC;

    @Test
    void anIdThatDoesNotMatchItsTypeIsRefusedWithoutBeingRepeated() {
        assertThatThrownBy(() -> new MusicItem(APPLE, MusicItem.Type.ALBUM, "87x<"))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("Not a valid id of type album");
        assertThatThrownBy(() -> new MusicItem(APPLE, MusicItem.Type.PLAYLIST, "4321"))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("Not a valid id of type playlist");
    }

    @Test
    void everyPartIsRequired() {
        assertThatThrownBy(() -> new MusicItem(null, MusicItem.Type.ALBUM, "1"))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new MusicItem(APPLE, null, "1")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new MusicItem(APPLE, MusicItem.Type.ALBUM, null))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void theKeyNamesTheItemAndToStringDoesNotShowTheId() {
        MusicItem item = new MusicItem(APPLE, MusicItem.Type.TRACK, "4321");

        assertThat(item.key()).isEqualTo("apple-music:track:4321");
        assertThat(item).hasToString("MusicItem[apple-music:track]");
    }

    @Test
    void anIdIsCheckedAgainstThePatternOfItsType() {
        assertThat(Stream.of("1", "1".repeat(20))).allMatch(id -> MusicItem.isId(APPLE, MusicItem.Type.ALBUM, id));
        assertThat(Stream.of("", "1".repeat(21), "12a", "1%3a", "1<", "1\n", "pl.1"))
            .noneMatch(id -> MusicItem.isId(APPLE, MusicItem.Type.TRACK, id));
        assertThat(Stream.of("pl.0", "pl.made-up-ID-1", "pl." + "a".repeat(64)))
            .allMatch(id -> MusicItem.isId(APPLE, MusicItem.Type.PLAYLIST, id));
        assertThat(Stream.of("1", "pl.", "pl." + "a".repeat(65), "pl.a_b", "plx1", "pl.1 "))
            .noneMatch(id -> MusicItem.isId(APPLE, MusicItem.Type.PLAYLIST, id));
    }

    @Test
    void aProviderAndATypeAreFoundByTheirExactNames() {
        assertThat(MusicItem.Provider.of("apple-music")).contains(APPLE);
        assertThat(MusicItem.Provider.of("Apple-Music")).isEmpty();
        assertThat(Stream.of(MusicItem.Type.values()))
            .allSatisfy(type -> assertThat(MusicItem.Type.of(type.label())).contains(type));
        assertThat(MusicItem.Type.of("song")).isEmpty();
    }
}
