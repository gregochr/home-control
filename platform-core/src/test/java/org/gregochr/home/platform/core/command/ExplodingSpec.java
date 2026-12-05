package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A spec whose name cannot be read once the test says so, so that the queue's own bookkeeping fails: the name is
 * read whenever an outcome is recorded.
 */
final class ExplodingSpec implements CommandSpec {

    private final CommandSpec real = TestSpecs.plain("real");
    private final AtomicBoolean boom;

    ExplodingSpec(AtomicBoolean boom) {
        this.boom = boom;
    }

    @Override
    public String name() {
        if (boom.get()) {
            throw new IllegalStateException("hook failed");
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
