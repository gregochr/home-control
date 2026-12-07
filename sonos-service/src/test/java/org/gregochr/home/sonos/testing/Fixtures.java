package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Loads the synthetic fixtures under {@code sonos/fixtures}. */
public final class Fixtures {

    private static final String ROOT = "/sonos/fixtures/";

    private Fixtures() {
    }

    /** The text of a fixture, such as {@code topology/stereo-pair.xml}, without its final newline. */
    public static String text(String name) {
        try (InputStream in = Fixtures.class.getResourceAsStream(ROOT + name)) {
            if (in == null) {
                throw new IllegalArgumentException("No fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** An attack fixture with its canary placeholder filled in with the path of a file that must never be read. */
    public static String attack(String name, Path canary) {
        String path = canary.toAbsolutePath().toString();
        return text(name).replace("@CANARY_PATH@", path.startsWith("/") ? path.substring(1) : path);
    }
}
