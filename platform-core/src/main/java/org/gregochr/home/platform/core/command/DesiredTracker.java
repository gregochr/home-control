package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * A resource's settling values, and the fold that turns them, the running command and the queued commands into
 * {@code desired} (docs/STEP-2.md "desired and settling").
 *
 * <p>Not thread-safe: the owning {@link ResourceQueue} calls it only under its lock. The projection hooks it calls
 * are the service's pure, non-blocking ones.
 */
final class DesiredTracker {

    /** One family's settling value and the timer that gives it up. */
    static final class Entry {
        private final Object value;
        private ScheduledHandle timer;

        private Entry(Object value) {
            this.value = value;
        }
    }

    private final FamilyProjection projection;
    private final Scheduler scheduler;
    private final Duration settleTimeout;
    private final BiConsumer<CommandFamily, Entry> onExpiry;
    private final Map<CommandFamily, Entry> settling = new LinkedHashMap<>();

    /**
     * Creates a tracker.
     *
     * @param projection reads families out of reported state
     * @param scheduler runs the settle timeouts
     * @param settleTimeout how long a settling value lasts without a matching report
     * @param onExpiry called, from the scheduler's thread and without any lock, when a value's time is up; it must
     *     take the queue lock and call {@link #expire}
     */
    DesiredTracker(FamilyProjection projection, Scheduler scheduler, Duration settleTimeout,
            BiConsumer<CommandFamily, Entry> onExpiry) {
        this.projection = projection;
        this.scheduler = scheduler;
        this.settleTimeout = settleTimeout;
        this.onExpiry = onExpiry;
    }

    /** Returns the family's state preceding a command: the settling value if there is one, else the report. */
    Object before(CommandFamily family, Object reported) {
        Entry entry = settling.get(family);
        return entry != null ? entry.value : projection.reported(reported, family);
    }

    /** Records what a succeeded command leaves behind: dependents' settling clears, its own family settles. */
    void succeeded(RunningCommand running, Outcome.Succeeded result) {
        running.command().spec().dependsOn().forEach(this::clear);
        Optional<CommandFamily> family = running.family();
        if (family.isPresent()) {
            Object value = result.applied() != null ? result.applied() : running.target();
            if (value != null) {
                set(family.get(), value);
            }
        }
    }

    /** Drops a family's settling value if it is still the one whose time is up; returns whether it was. */
    boolean expire(CommandFamily family, Entry entry) {
        return settling.remove(family, entry);
    }

    /** Drops every settling value that a new report matches. */
    void settleOnReport(Object reported) {
        settling.entrySet().removeIf(mapping -> {
            CommandFamily family = mapping.getKey();
            Entry entry = mapping.getValue();
            boolean settled = projection.settledBy(family, entry.value, projection.reported(reported, family));
            if (settled) {
                entry.timer.cancel();
            }
            return settled;
        });
    }

    /** Drops every settling value (for effects on other resources, such as all-off). */
    void clearAll() {
        settling.values().forEach(entry -> entry.timer.cancel());
        settling.clear();
    }

    /**
     * Folds {@code desired} for every family that has a settling value, a running command or a queued command.
     * Per family the fold starts from the settling value, else the reported one, then applies the running command's
     * frozen target, then each queued command's {@code desired(before)} in order. Families whose result is unknown
     * (null) are left out.
     */
    Map<String, Object> fold(Object reported, RunningCommand running, List<QueuedCommand> queued) {
        Set<CommandFamily> families = new LinkedHashSet<>(settling.keySet());
        if (running != null) {
            running.family().ifPresent(families::add);
        }
        queued.forEach(command -> command.spec().family().ifPresent(families::add));
        Map<String, Object> desired = new TreeMap<>();
        for (CommandFamily family : families) {
            Object value = foldFamily(family, reported, running, queued);
            if (value != null) {
                desired.put(family.name(), value);
            }
        }
        return desired;
    }

    private Object foldFamily(CommandFamily family, Object reported, RunningCommand running,
            List<QueuedCommand> queued) {
        Optional<CommandFamily> wanted = Optional.of(family);
        Object value = before(family, reported);
        if (running != null && wanted.equals(running.family())) {
            value = running.target();
        }
        for (QueuedCommand command : queued) {
            if (wanted.equals(command.spec().family())) {
                value = command.spec().desired(value);
            }
        }
        return value;
    }

    private void clear(CommandFamily family) {
        Entry old = settling.remove(family);
        if (old != null) {
            old.timer.cancel();
        }
    }

    private void set(CommandFamily family, Object value) {
        clear(family);
        Entry entry = new Entry(value);
        entry.timer = scheduler.schedule(() -> onExpiry.accept(family, entry), settleTimeout);
        settling.put(family, entry);
    }
}
