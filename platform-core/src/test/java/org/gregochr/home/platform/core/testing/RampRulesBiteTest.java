package org.gregochr.home.platform.core.testing;

import org.gregochr.home.archfixtures.service.Neutral;
import org.gregochr.home.archfixtures.service.RunnerHolder;
import org.gregochr.home.archfixtures.service.api.Endpoint;
import org.gregochr.home.archfixtures.service.config.RunnerWiring;
import org.gregochr.home.platform.core.command.RampRunner;
import org.junit.jupiter.api.Test;

/** {@link ServiceRules#rampRunnerOnlyIn} fails for a service class that uses the ramp runner, and passes for config. */
class RampRulesBiteTest {

    private static final String BASE = "org.gregochr.home.archfixtures.service";
    private static final String RUNNER = "has type <" + RampRunner.class.getName() + ">";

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
}
