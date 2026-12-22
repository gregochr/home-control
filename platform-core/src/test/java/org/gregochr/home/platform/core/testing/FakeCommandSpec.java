package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.RampEffect;

/**
 * A {@link CommandSpec} built from plain values and lambdas, for tests of the queues and of services. Defaults: no
 * family, no dependencies, not read at run time, never stale, covers nothing, combines with nothing, and
 * {@code desired} returns its argument.
 */
public final class FakeCommandSpec implements CommandSpec {

    private final String name;
    private final CommandFamily family;
    private final Set<CommandFamily> dependsOn;
    private final boolean readsAtRunTime;
    private final Duration staleAfter;
    private final boolean settlesOnApply;
    private final Duration settleTimeout;
    private final Predicate<Object> carriesOver;
    private final Predicate<CommandSpec> covers;
    private final Function<CommandSpec, Optional<Combination>> combine;
    private final UnaryOperator<Object> desired;
    private final Object payload;
    private final Function<CommandFamily, RampEffect> onRamp;

    private FakeCommandSpec(Builder builder) {
        this.name = builder.name;
        this.family = builder.family;
        this.dependsOn = Set.copyOf(builder.dependsOn);
        this.readsAtRunTime = builder.readsAtRunTime;
        this.staleAfter = builder.staleAfter;
        this.settlesOnApply = builder.settlesOnApply;
        this.settleTimeout = builder.settleTimeout;
        this.carriesOver = builder.carriesOver;
        this.covers = builder.covers;
        this.combine = builder.combine;
        this.desired = builder.desired;
        this.payload = builder.payload;
        this.onRamp = builder.onRamp;
    }

    @Override
    public RampEffect onRamp(CommandFamily ramping) {
        return onRamp == null ? CommandSpec.super.onRamp(ramping) : onRamp.apply(ramping);
    }

    /**
     * Starts a spec.
     *
     * @param name the command name
     * @return a builder
     */
    public static Builder named(String name) {
        return new Builder(name);
    }

    /**
     * Returns whatever the test attached to the spec, so {@code covers} and {@code combine} can compare payloads.
     *
     * @return the payload, or null
     */
    public Object payload() {
        return payload;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.ofNullable(family);
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return dependsOn;
    }

    @Override
    public boolean readsAtRunTime() {
        return readsAtRunTime;
    }

    @Override
    public Optional<Duration> staleAfter() {
        return Optional.ofNullable(staleAfter);
    }

    @Override
    public boolean settlesOnApply() {
        return settlesOnApply;
    }

    @Override
    public Optional<Duration> settleTimeout() {
        return Optional.ofNullable(settleTimeout);
    }

    @Override
    public boolean carriesOver(Object before) {
        return carriesOver.test(before);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return covers.test(earlier);
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        return combine.apply(earlierAdjacent);
    }

    @Override
    public Object desired(Object before) {
        return desired.apply(before);
    }

    @Override
    public String toString() {
        return name;
    }

    /** Builds a {@link FakeCommandSpec}. */
    public static final class Builder {
        private final String name;
        private CommandFamily family;
        private final Set<CommandFamily> dependsOn = new LinkedHashSet<>();
        private boolean readsAtRunTime;
        private Duration staleAfter;
        private boolean settlesOnApply;
        private Duration settleTimeout;
        private Predicate<Object> carriesOver = before -> false;
        private Predicate<CommandSpec> covers = earlier -> false;
        private Function<CommandSpec, Optional<Combination>> combine = earlier -> Optional.empty();
        private UnaryOperator<Object> desired = before -> before;
        private Object payload;
        private Function<CommandFamily, RampEffect> onRamp;

        private Builder(String name) {
            this.name = name;
        }

        /**
         * Sets the family.
         *
         * @param familyName the family's name
         * @return this
         */
        public Builder family(String familyName) {
            this.family = CommandFamily.of(familyName);
            return this;
        }

        /**
         * Adds the families the command depends on.
         *
         * @param familyNames the names
         * @return this
         */
        public Builder dependsOn(String... familyNames) {
            Arrays.stream(familyNames).map(CommandFamily::of).forEach(dependsOn::add);
            return this;
        }

        /**
         * Marks the command as reading state at run time.
         *
         * @return this
         */
        public Builder readsAtRunTime() {
            this.readsAtRunTime = true;
            return this;
        }

        /**
         * Sets the staleness limit.
         *
         * @param limit how long the command may wait
         * @return this
         */
        public Builder staleAfter(Duration limit) {
            this.staleAfter = limit;
            return this;
        }

        /**
         * Marks the command as having applied its result itself, so nothing settles after it.
         *
         * @return this
         */
        public Builder settlesOnApply() {
            this.settlesOnApply = true;
            return this;
        }

        /**
         * Sets how long the command's result may settle, in place of the queue's default.
         *
         * @param limit the settle timeout
         * @return this
         */
        public Builder settleTimeout(Duration limit) {
            this.settleTimeout = limit;
            return this;
        }

        /**
         * Sets from which states before it the command only carries the state over.
         *
         * @param test the predicate on the state before
         * @return this
         */
        public Builder carriesOver(Predicate<Object> test) {
            this.carriesOver = test;
            return this;
        }

        /**
         * Sets which earlier commands this one covers.
         *
         * @param test the predicate
         * @return this
         */
        public Builder covers(Predicate<CommandSpec> test) {
            this.covers = test;
            return this;
        }

        /**
         * Sets how this command combines with the adjacent earlier one.
         *
         * @param function the combination rule
         * @return this
         */
        public Builder combine(Function<CommandSpec, Optional<Combination>> function) {
            this.combine = function;
            return this;
        }

        /**
         * Sets the target function.
         *
         * @param function computes the target from the state before
         * @return this
         */
        public Builder desired(UnaryOperator<Object> function) {
            this.desired = function;
            return this;
        }

        /**
         * Attaches a value for tests to compare.
         *
         * @param value the payload
         * @return this
         */
        public Builder payload(Object value) {
            this.payload = value;
            return this;
        }

        /**
         * Sets what the command does to a ramp (the default cancels a ramp of the command's own family).
         *
         * @param function the effect, by the family the ramp writes
         * @return this
         */
        public Builder onRamp(Function<CommandFamily, RampEffect> function) {
            this.onRamp = function;
            return this;
        }

        /**
         * Builds the spec.
         *
         * @return the spec
         */
        public FakeCommandSpec build() {
            return new FakeCommandSpec(this);
        }
    }
}
