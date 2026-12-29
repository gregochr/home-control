package org.gregochr.home.sonos.command;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.assertj.core.api.SoftAssertions;

/**
 * One run of random stories, lived seed by seed and written down in a form made for a machine, for
 * {@code scripts/count-stories.sh} (version 3, section 16). A story that throws is a red story with its seed, and the
 * run goes on. Nothing here judges: the checks and excuses are the stories' own.
 */
final class StoryRun {

    private static final Pattern CHECK = Pattern.compile(": (check \\d)");

    private final String name;
    private final int planned;
    private final HouseholdWorld.Aim aim;
    private final List<String> lines = new ArrayList<>();
    final List<String> found = new ArrayList<>();
    final Map<String, Integer> byName = new TreeMap<>();
    int touched;
    int plainOnOwn;
    int released;

    StoryRun(String name, int planned, HouseholdWorld.Aim aim) {
        this.name = name;
        this.planned = planned;
        this.aim = aim;
    }

    /**
     * Lives the stories of seeds 0 on, or only the one {@code stories.only} names.
     *
     * @param touches whether an excuse of this name counts the story as touched
     */
    StoryRun live(Predicate<String> touches) {
        Long only = Long.getLong("stories.only");
        for (long seed = 0; seed < planned; seed++) {
            if (only == null || only == seed) {
                story(seed, touches);
            }
        }
        return this;
    }

    private void story(long seed, Predicate<String> touches) {
        Set<String> excused = new TreeSet<>();
        Household.Lived lived;
        try {
            lived = Household.lived(seed, excused, null, aim);
        } catch (RuntimeException | AssertionError | StackOverflowError thrown) {
            String what = flat(String.valueOf(thrown));
            lines.add("crash\t" + seed + "\t" + what);
            found.add("seed " + seed + ": crashed: " + what);
            return;
        }
        plainOnOwn += lived.plainOnOwn();
        released += lived.releases() == 0 ? 0 : 1;
        String wrong = lived.wrong();
        if (wrong != null) {
            found.add(wrong);
            lines.add("red\t" + seed + "\t" + check(wrong) + "\t" + flat(wrong));
        }
        excused.forEach(excuse -> {
            byName.merge(excuse, 1, Integer::sum);
            lines.add("excused\t" + seed + "\t" + excuse);
        });
        touched += excused.stream().anyMatch(touches) ? 1 : 0;
        // Last: the story has ended.
        lines.add("story\t" + seed);
    }

    private static String check(String wrong) {
        if (wrong.contains("told too late")) {
            return "too-late";
        }
        Matcher matcher = CHECK.matcher(wrong);
        return matcher.find() ? matcher.group(1) : "other";
    }

    private static String flat(String line) {
        return line.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /**
     * Writes the run down, then fails on a red story or on an excuse over its limits (asserted whether or not there
     * are reds, section 15). A run of another size than agreed has no limits.
     */
    void judge() {
        List<String> over = planned == 400 || planned == 4_000
            ? Excuses.over(name, planned, touched, byName) : List.of();
        write(over);
        SoftAssertions.assertSoftly(all -> {
            all.assertThat(found).isEmpty();
            Excuses.assertWithin(all, over);
        });
    }

    /** @param faults what else the test is about to fail on, each by name */
    private void write(List<String> faults) {
        List<String> all = new ArrayList<>(List.of("count-stories\t1", "run\t" + name,
            "start\t" + Long.getLong("stories.start", 0L), "planned\t" + planned));
        all.addAll(lines);
        Excuses.ceilings(name).forEach((excuse, most) -> all.add("ceiling\t" + excuse + "\t" + most));
        faults.forEach(fault -> all.add("fault\t" + flat(fault)));
        all.add("end\t" + name);
        try {
            Path dir = Path.of(System.getProperty("stories.results", "target/story-counts"));
            Files.createDirectories(dir);
            Files.write(dir.resolve(name + ".tsv"), all, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
