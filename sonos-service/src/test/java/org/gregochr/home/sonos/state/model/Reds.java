package org.gregochr.home.sonos.state.model;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * A red's own recorded story, written as it happens: a general seed need not play the same in another build, so the
 * story is what is kept of it. {@code -Dmodel.reds=<directory>} asks for them.
 */
final class Reds {

    private static final String DIRECTORY = System.getProperty("model.reds");

    private Reds() {
    }

    static boolean wanted() {
        return DIRECTORY != null;
    }

    static void keep(String name, List<String> story) {
        if (!wanted()) {
            return;
        }
        try {
            Path kept = Files.createDirectories(Path.of(DIRECTORY));
            Files.write(kept.resolve(name + "-order" + Hashes.ORDER + ".log"), story);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
