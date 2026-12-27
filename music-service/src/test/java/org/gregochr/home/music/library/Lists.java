package org.gregochr.home.music.library;

import java.nio.charset.StandardCharsets;

/** Made-up list files for the tests. No id in them is anyone's. */
final class Lists {

    static final String PLAYLIST = "pl.0123456789abcdef0123456789abcdef";

    static final String GOOD = """
        entries:
          calm: { name: Calm, item: { provider: global-player, type: station, id: global_svc_374 } }
          dinner: { name: Dinner, link: "https://music.apple.com/gb/playlist/dinner/%s", shuffle: true }
        """.formatted(PLAYLIST);

    static final String CALM_ONLY = """
        entries:
          calm: { name: Calm, item: { provider: global-player, type: station, id: global_svc_374 } }
        """;

    static final String ONE_RIGHT_ONE_WRONG = """
        entries:
          calm: { name: Calm, item: { provider: global-player, type: station, id: global_svc_374 } }
          wrong: { name: Wrong }
        """;

    static final String EMPTY_LIST = "entries: {}\n";

    private Lists() {
    }

    static FileRead read(String text) {
        return FileRead.of(text.getBytes(StandardCharsets.UTF_8));
    }

    static ParsedList parse(String text) {
        return ListParser.parse(text.getBytes(StandardCharsets.UTF_8));
    }
}
