package org.gregochr.home.platform.core;

import org.gregochr.home.archfixtures.ramp.Clean;
import org.gregochr.home.archfixtures.ramp.Offender;
import org.gregochr.home.platform.core.testing.RuleBites;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.Test;

/**
 * The rule that the ramp package depends only on itself and the JDK bites. (That only {@code command} may use the
 * package is the layered rule beside it, ArchUnit's own mechanism, which the layers test already runs.)
 */
class RampMathsRuleBiteTest {

    private static final String FIXTURES = "org.gregochr.home.archfixtures.ramp..";

    @Test
    void aRampClassThatDependsOnAnotherPlatformPackageIsRefused() {
        RuleBites.assertRejects(PlatformLayersArchitectureTest.rampMathsUseOnlyTheJdk(FIXTURES),
            "has type <" + Deadline.class.getName() + ">", Offender.class);
    }

    @Test
    void aRampClassThatUsesOnlyTheJdkAndItsOwnPackageIsAccepted() {
        RuleBites.assertAccepts(PlatformLayersArchitectureTest.rampMathsUseOnlyTheJdk(FIXTURES), Clean.class);
    }
}
