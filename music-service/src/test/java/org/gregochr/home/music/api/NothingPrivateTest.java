package org.gregochr.home.music.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.music.provider.Found;
import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;

/** What a record prints ends up in logs, so none prints an id or a name of what was found. */
class NothingPrivateTest {

    private static final String ID = "pl.0123456789abcdef";

    @Test
    void neitherAnAnswerNorItsBodyPrintsWhatItHolds() {
        Found found = new Found(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST, ID),
            "secret name", "secret artist");

        assertThat(found.toString()).contains("apple-music:playlist").doesNotContain(ID, "secret");
        assertThat(SearchBody.of(List.of(found)).results().get(0).toString()).contains("apple-music:playlist")
            .doesNotContain(ID, "secret");
    }
}
