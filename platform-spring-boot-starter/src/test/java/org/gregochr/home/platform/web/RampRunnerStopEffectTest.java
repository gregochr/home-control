package org.gregochr.home.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampCommand;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampStart;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.ramp.Stepping;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.web.fixture.LampController;
import org.gregochr.home.platform.web.fixture.LampSpecs;
import org.gregochr.home.platform.web.lifecycle.ServiceLifecycle;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/** What stopping the service does to a ramp that is installed: the effect of the runner's stop, seen from outside. */
@Tag("spring")
class RampRunnerStopEffectTest {

    private static final Scale SCALE = new Scale(1, 0, 100, 1, 1, Stepping.GLIDING, 0);
    private static final ServiceDescriptor LAMP = new ServiceDescriptor(ResourceKey.of("lamp"));

    /** A ramp command that starts a one-minute ramp when it runs. */
    private record LampRamp() implements RampCommand {

        @Override
        public String rampKey() {
            return "dusk";
        }

        @Override
        public String fingerprint() {
            return "dusk-body";
        }

        @Override
        public String name() {
            return "ramp";
        }

        @Override
        public Optional<CommandFamily> family() {
            return Optional.of(new CommandFamily("brightness"));
        }

        @Override
        public Set<CommandFamily> dependsOn() {
            return Set.of(new CommandFamily("brightness"));
        }

        @Override
        public boolean readsAtRunTime() {
            return false;
        }

        @Override
        public Optional<Duration> staleAfter() {
            return Optional.empty();
        }

        @Override
        public boolean covers(CommandSpec earlier) {
            return false;
        }

        @Override
        public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
            return Optional.empty();
        }

        @Override
        public Object desired(Object before) {
            return before;
        }

        @Override
        public RampEffect onRamp(CommandFamily ramping) {
            return RampEffect.NONE;
        }
    }

    private static final CommandExecutor STARTS_A_RAMP = (command, context) -> {
        java.time.Instant now = context.clock().instant();
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, SCALE, 80, 20, null, null, 60_000);
        return new Outcome.Ongoing(new RampStart("dusk", "dusk-body", plan, now, context.ticker().getAsLong(), 80,
            false, false, Set.of(), List.of()));
    };

    private final WebApplicationContextRunner service = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
            HomePlatformWebAutoConfiguration.class, HomePlatformServiceAutoConfiguration.class))
        .withBean(ServiceDescriptor.class, () -> LAMP)
        .withBean(CommandExecutor.class, () -> STARTS_A_RAMP)
        .withBean(FamilyProjection.class, LampSpecs.Projection::new)
        .withBean(RampPacer.class, () -> new RampPacer() {
            @Override
            public Optional<Long> nextCall(RampView ramp, long nowTick) {
                return Optional.empty();
            }

            @Override
            public List<RampView> choose(java.util.Collection<RampView> due, long nowTick) {
                return List.of();
            }
        });

    @Test
    void anInstalledRampEndsAbandonedWhenTheServiceStops() {
        service.run(context -> {
            assertThat(context).hasNotFailed();
            ResourceId porch = LampController.lamp("porch");
            context.getBean(DeviceReports.class).register(porch);
            CommandQueues queues = context.getBean(CommandQueues.class);
            context.getBean(ServiceLifecycle.class).start();
            CommandId id = queues.enqueue(porch, new LampRamp(), "test");
            Bounded.result(queues.outcomes().awaitStarted(id, Duration.ofSeconds(10)));
            assertThat(queues.ledger().ramp(porch)).isPresent();

            context.getBean(ServiceLifecycle.class).stop();

            assertThat(queues.status(id).orElseThrow().outcome()).isInstanceOf(Outcome.Abandoned.class);
            assertThat(queues.ledger().ramp(porch)).isEmpty();
        });
    }
}
