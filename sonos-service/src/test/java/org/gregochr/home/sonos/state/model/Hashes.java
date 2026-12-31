package org.gregochr.home.sonos.state.model;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Gives every enum constant of this project its hash code before any seed runs, in one order. An enum hashes by
 * identity, and the service keys maps by records that hold one, so the order it does its work in, and with it what a
 * seed does, would otherwise hang on which seed first hashed which constant. The order is the service's own to vary
 * in real life, so a long run draws one with {@code -Dmodel.order}: give the same number to repeat its seeds.
 */
final class Hashes {

    /** The order the constants are hashed in: 0, what the build uses, is their names'. */
    static final long ORDER = Long.getLong("model.order", 0L);

    private static final int BASE = 1 << 20;

    private static boolean pinned;

    private Hashes() {
    }

    static synchronized void pin() {
        if (pinned) {
            return;
        }
        pinned = true;
        List<String> names = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(FileSystems.getDefault().getSeparator()
                .equals("/") ? ":" : ";")) {
            names.addAll(classesIn(Path.of(entry)));
        }
        List<Object> constants = new ArrayList<>();
        names.stream().filter(name -> name.startsWith("org/gregochr/home/")).distinct()
            .sorted(Comparator.comparing((String name) -> name.contains("/state/model/")).thenComparing(name -> name))
            .forEach(name -> add(name, constants));
        if (ORDER != 0) {
            Collections.shuffle(constants, new Random(ORDER));
        }
        base();
        constants.forEach(System::identityHashCode);
    }

    private static void add(String name, List<Object> constants) {
        try {
            Class<?> type = Class.forName(name.replace('/', '.'), false, Hashes.class.getClassLoader());
            if (type.isEnum()) {
                Collections.addAll(constants, type.getEnumConstants());
            }
        } catch (ClassNotFoundException | LinkageError e) {
            throw new IllegalStateException(name, e);
        }
    }

    /**
     * With {@code -XX:hashCode=3} identity hashes are a count, so a seed can be played again in another build: the
     * count is brought to one number first, whatever the build had hashed before. Otherwise nothing is done, and a
     * general seed repeats only within its own build.
     */
    private static void base() {
        int first = System.identityHashCode(new Object());
        if (System.identityHashCode(new Object()) != first + 1) {
            return;
        }
        while (System.identityHashCode(new Object()) < BASE) {
            // each new object takes the next number
        }
    }

    private static List<String> classesIn(Path entry) {
        try {
            if (Files.isDirectory(entry)) {
                try (Stream<Path> files = Files.walk(entry)) {
                    return files.map(file -> entry.relativize(file).toString()).filter(n -> n.endsWith(".class"))
                        .map(n -> n.substring(0, n.length() - ".class".length())).toList();
                }
            }
            if (!entry.toString().endsWith(".jar") || !entry.getFileName().toString().startsWith("platform-")) {
                return List.of();
            }
            try (JarFile jar = new JarFile(entry.toFile())) {
                return jar.stream().map(e -> e.getName()).filter(n -> n.endsWith(".class"))
                    .map(n -> n.substring(0, n.length() - ".class".length())).toList();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
