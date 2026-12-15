package org.gregochr.home.platform.core.testing;

import org.gregochr.home.archfixtures.service.Neutral;
import org.gregochr.home.archfixtures.service.RunnerHolder;
import org.gregochr.home.archfixtures.service.api.Endpoint;
import org.gregochr.home.archfixtures.service.command.PolicyFactory;
import org.gregochr.home.archfixtures.service.config.PolicyWiring;
import org.gregochr.home.archfixtures.service.config.RunnerBuilder;
import org.gregochr.home.archfixtures.service.config.RunnerWiring;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampWatch;
import org.junit.jupiter.api.Test;

/** The ramp rules of {@link ServiceRules} fail for the class that breaks them and pass for the one that may. */
class RampRulesBiteTest {

    private static final String BASE = "org.gregochr.home.archfixtures.service";
    private static final String RUNNER = "has type <" + RampRunner.class.getName() + ">";
    private static final String PACER = "has return type <" + RampPacer.class.getName() + ">";
    private static final String WATCH = "has return type <" + RampWatch.class.getName() + ">";
    private static final String CONSTRUCTS = "calls constructor <" + RampRunner.class.getName() + ".<init>(";

    @Test
    void aClassOutsideConfigMayNotUseTheRampRunner() {
        RuleBites.assertRejects(ServiceRules.rampRunnerOnlyIn(BASE), RUNNER, RunnerHolder.class, RunnerWiring.class,
            Neutral.class);
    }

    @Test
    void theConfigPackageMayUseTheRampRunnerAndAnEndpointMayNot() {
        RuleBites.assertAccepts(ServiceRules.rampRunnerOnlyIn(BASE), RunnerWiring.class, Neutral.class);
        RuleBites.assertRejects(ServiceRules.rampRunnerOnlyIn(BASE), RUNNER, RunnerHolder.class);
        RuleBites.assertAccepts(ServiceRules.rampRunnerOnlyIn(BASE), Endpoint.class);
    }

    @Test
    void noClassMayConstructTheRampRunnerNotEvenInConfig() {
        RuleBites.assertRejects(ServiceRules.noServiceClassConstructsTheRampRunner(BASE), CONSTRUCTS,
            RunnerBuilder.class, RunnerWiring.class, Neutral.class);
        RuleBites.assertAccepts(ServiceRules.noServiceClassConstructsTheRampRunner(BASE), RunnerWiring.class,
            RunnerHolder.class, Neutral.class);
    }

    @Test
    void onlyConfigMaySupplyTheRampPacer() {
        RuleBites.assertRejects(ServiceRules.rampPolicyBeansOnlyIn(BASE), PACER, PolicyFactory.class,
            PolicyWiring.class, Neutral.class);
        RuleBites.assertAccepts(ServiceRules.rampPolicyBeansOnlyIn(BASE), PolicyWiring.class, Neutral.class);
    }

    @Test
    void onlyConfigMaySupplyTheRampWatch() {
        RuleBites.assertRejects(ServiceRules.rampWatchBeanOnlyIn(BASE), WATCH, PolicyFactory.class,
            PolicyWiring.class, Neutral.class);
        RuleBites.assertAccepts(ServiceRules.rampWatchBeanOnlyIn(BASE), PolicyWiring.class, Neutral.class);
    }
}
