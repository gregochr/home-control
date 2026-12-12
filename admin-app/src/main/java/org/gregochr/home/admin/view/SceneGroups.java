package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueEntry;
import org.gregochr.home.admin.read.Checks;
import org.gregochr.home.admin.read.HueGroup;

/** Builds the scenes' groups: every display rule of a scene lives here, in Java, where the gates measure it. */
final class SceneGroups {

    private static final String KIND = "scenes";
    private static final String ROOMS = "rooms";
    private static final String ZONES = "zones";
    private static final String NO_GROUP = "No room or zone";

    private SceneGroups() {
    }

    /** A scene's group as its path names it: {@code rooms/lounge} is the kind {@code rooms} and the key. */
    private record Path(String kind, String key) {

        String text() {
            return kind + "/" + key;
        }

        String word() {
            return ROOMS.equals(kind) ? "room" : "zone";
        }

        static Optional<Path> parse(String text) {
            int slash = text.indexOf('/');
            if (slash < 0) {
                return Optional.empty();
            }
            String kind = text.substring(0, slash);
            String key = text.substring(slash + 1);
            boolean known = ROOMS.equals(kind) || ZONES.equals(kind);
            return known && Checks.key(key) ? Optional.of(new Path(kind, key)) : Optional.empty();
        }
    }

    /**
     * Groups the scenes of a Hue catalogue by the room or zone they belong to, with the group's name, and marks the
     * one a group reports as active. Groups are by name and keep the scenes with no group last.
     *
     * @param catalogue what the bridge service listed
     * @param groups the rooms and zones of the state, whose {@code activeScene} says which scene is on; empty when
     *     the state could not be read
     * @return one group for each room or zone that has scenes, then the scenes that have none
     */
    static List<SceneGroup> of(Catalogue catalogue, List<HueGroup> groups) {
        Map<String, String> active = new HashMap<>();
        for (HueGroup group : groups) {
            // A group with no active scene maps to null, which no scene key equals.
            active.put(group.kind() + "/" + group.key(), group.activeScene());
        }
        Map<Optional<Path>, List<SceneRow>> byGroup = new LinkedHashMap<>();
        for (CatalogueEntry entry : catalogue.entries()) {
            if (KIND.equals(entry.kind())) {
                Optional<Path> path = Path.parse(entry.group());
                boolean on = path.isPresent() && entry.key().equals(active.get(path.get().text()));
                byGroup.computeIfAbsent(path, none -> new ArrayList<>()).add(row(entry, on));
            }
        }
        List<Built> found = new ArrayList<>();
        byGroup.forEach((path, rows) -> found.add(new Built(path.map(Path::text).orElse(""),
            group(path, rows, catalogue))));
        found.sort(Comparator.comparing((Built built) -> built.group().groupKind().isEmpty())
            .thenComparing(built -> built.group().groupName().toLowerCase(Locale.ROOT))
            .thenComparing(built -> built.group().groupName()).thenComparing(Built::pathText));
        return found.stream().map(Built::group).toList();
    }

    /** A group with the path it was made from, which breaks a tie between two groups of one name. */
    private record Built(String pathText, SceneGroup group) {
    }

    private static SceneGroup group(Optional<Path> path, List<SceneRow> rows, Catalogue catalogue) {
        List<SceneRow> sorted = rows.stream()
            .sorted(Comparator.comparing((SceneRow row) -> row.sceneName().toLowerCase(Locale.ROOT))
                .thenComparing(SceneRow::sceneKey))
            .toList();
        if (path.isEmpty()) {
            return new SceneGroup(NO_GROUP, "", false, sorted);
        }
        return new SceneGroup(catalogue.nameOf(path.get().kind(), path.get().key()), path.get().word(), true, sorted);
    }

    private static SceneRow row(CatalogueEntry entry, boolean active) {
        String name = entry.name().isEmpty() ? entry.key() : entry.name();
        boolean hasLevel = entry.level() != null;
        return new SceneRow(name, entry.key(), hasLevel, hasLevel ? Percent.text(entry.level()) : "", active,
            "POST /v1/scenes/" + entry.key() + "/recall");
    }
}
