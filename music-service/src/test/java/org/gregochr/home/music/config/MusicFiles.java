package org.gregochr.home.music.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Made-up list files for the tests of the running service. */
public final class MusicFiles {

    /** A playlist id that is nobody's. */
    public static final String PLAYLIST = "pl.0123456789abcdef0123456789abcdef";

    /** Two entries, both right. */
    public static final String GOOD = """
        entries:
          calm: { name: Calm, item: { provider: global-player, type: station, id: global_svc_374 } }
          dinner: { name: Dinner, link: "https://music.apple.com/gb/playlist/dinner/%s", shuffle: true }
        """.formatted(PLAYLIST);

    /** One of them. */
    public static final String CALM_ONLY = """
        entries:
          calm: { name: Calm, item: { provider: global-player, type: station, id: global_svc_374 } }
        """;

    /** GOOD with a mistake in its second entry. */
    public static final String ONE_WRONG = CALM_ONLY + "  dinner: { name: Dinner }\n";

    private MusicFiles() {
    }

    /** A new list file holding the text, gone when the JVM ends. */
    public static Path temporary(String content) {
        try {
            Path file = Files.createTempFile("music", ".yaml");
            file.toFile().deleteOnExit();
            return Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
