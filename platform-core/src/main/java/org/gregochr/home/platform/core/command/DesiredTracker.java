package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
        private Object value;
        private ScheduledHandle timer;

        private Entry(Object value) {
            this.value = value;
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(DesiredTracker.class);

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
     * @param settleTimeout how long a settling value lasts without a matching report, unless a
     *     command's spec names its own {@link CommandSpec#settleTimeout()}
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

    /**
     * Records what a succeeded command leaves behind: dependents' settling clears, and its own family's settling
     * value is replaced by the applied value or the frozen target, or cleared if there is none, or if a report that
     * arrived while the command ran already shows it. A command whose spec {@linkplain CommandSpec#settlesOnApply()
     * settles on apply} leaves no settling value at all: it published its result before it succeeded, or it has no
     * target of its own to wait for. A command whose spec {@linkplain CommandSpec#carriesOver(Object) carries over}
     * the state before it only rewrites a settling value of its family that still exists, and does not clear that
     * family even when it depends on it.
     */
    void succeeded(RunningCommand running, Outcome.Succeeded result, Object reported) {
        Optional<CommandFamily> family = running.family();
        Optional<CommandFamily> carried = family.filter(
            ignored -> running.command().spec().carriesOver(running.before()));
        running.command().spec().dependsOn().stream()
            .filter(dependency -> !carried.equals(Optional.of(dependency)))
            .forEach(this::clear);
        if (carried.isPresent()) {
            carryOver(running, carried.get(), reported);
        } else if (family.isPresent()) {
            Object value = result.applied() != null ? result.applied() : running.target();
            clear(family.get());
            if (!running.command().spec().settlesOnApply() && value != null
                && !reportedWhileRunning(running, family.get(), value, reported)) {
                set(family.get(), value, running.command().spec().settleTimeout().orElse(settleTimeout));
            }
        }
    }

    /**
     * Gives a family's settling value, if it still has one, the command's target, on the same entry so that the
     * timer keeps its time. It is dropped instead if the target is unknown, or if a report that arrived while the
     * command ran already shows it.
     */
    private void carryOver(RunningCommand running, CommandFamily family, Object reported) {
        Entry entry = settling.get(family);
        if (entry == null) {
            return;
        }
        Object target = running.target();
        if (target == null || reportedWhileRunning(running, family, target, reported)) {
            clear(family);
        } else {
            entry.value = target;
        }
    }

    private boolean reportedWhileRunning(RunningCommand running, CommandFamily family, Object value,
            Object reported) {
        return !Objects.equals(running.reported(), reported) && matches(family, value, reported);
    }

    private boolean matches(CommandFamily family, Object value, Object reported) {
        Object current = projection.reported(reported, family);
        return current != null && projection.settledBy(family, value, current);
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
            boolean settled = matches(family, entry.value, reported);
            if (settled) {
                entry.timer.cancel();
            }
            return settled;
        });
    }

    /** Drops every settling value. */
    void clearAll() {
        clear(family -> true);
    }

    /** Drops the settling values of these families, and keeps every other. */
    void clear(Set<CommandFamily> families) {
        clear(families::contains);
    }

    private void clear(Predicate<CommandFamily> which) {
        settling.entrySet().removeIf(mapping -> {
            boolean matched = which.test(mapping.getKey());
            if (matched) {
                mapping.getValue().timer.cancel();
            }
            return matched;
        });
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

    /**
     * The resource's new state: the report, the folded desired and the pending command. The ramp is left null: the
     * ramp belongs to the store, so the caller stamps the stored one onto this state inside the store's update.
     */
    ResourceState state(Object reported, String pending, RunningCommand running, List<QueuedCommand> queued) {
        try {
            return new ResourceState(reported, fold(reported, running, queued), pending, null);
        } catch (RuntimeException e) {
            LOG.error("Could not recompute desired, so it is left out", e);
            return new ResourceState(reported, null, pending, null);
        }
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

    private void set(CommandFamily family, Object value, Duration timeout) {
        clear(family);
        Entry entry = new Entry(value);
        entry.timer = scheduler.schedule(() -> onExpiry.accept(family, entry), timeout);
        settling.put(family, entry);
    }
}
