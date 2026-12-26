package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A lighting "on" that runs something, once, the next time its name is read. A lock-free status read of a queued
 * command reads the name after it has taken the queue's view, and recording an outcome reads it before the outcome is
 * in the store, so a test can act at either moment.
 */
final class HookedSpec implements CommandSpec {

    private final CommandSpec real = TestSpecs.on();
    private final AtomicReference<Runnable> next = new AtomicReference<>();

    void onNextName(Runnable hook) {
        next.set(hook);
    }

    @Override
    public String name() {
        Runnable hook = next.getAndSet(null);
        if (hook != null) {
            hook.run();
        }
        return real.name();
    }

    @Override
    public Optional<CommandFamily> family() {
        return real.family();
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return real.dependsOn();
    }

    @Override
    public boolean readsAtRunTime() {
        return real.readsAtRunTime();
    }

    @Override
    public Optional<Duration> staleAfter() {
        return real.staleAfter();
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return real.covers(earlier);
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        return real.combineWith(earlierAdjacent);
    }

    @Override
    public Object desired(Object before) {
        return real.desired(before);
    }
}
