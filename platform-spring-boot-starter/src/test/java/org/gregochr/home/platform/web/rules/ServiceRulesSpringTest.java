package org.gregochr.home.platform.web.rules;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.archfixtures.web.svc.api.Controller;
import org.gregochr.home.archfixtures.web.svc.config.Wiring;
import org.gregochr.home.archfixtures.web.svc.domain.Plain;
import org.gregochr.home.archfixtures.web.svc.domain.UsesSpring;
import org.gregochr.home.archfixtures.web.svc.domain.UsesStarter;
import org.gregochr.home.platform.core.testing.RuleBites;
import org.gregochr.home.platform.core.testing.ServiceRules;
import org.junit.jupiter.api.Test;

/**
 * {@link ServiceRules#springOnlyIn} and {@link ServiceRules#starterWebOnlyIn} fail for a class outside the allowed
 * packages that uses Spring or the starter's web package, and pass for the allowed packages. They live here because
 * a fixture needs Spring and the starter on its classpath, which platform-core's tests do not have.
 */
class ServiceRulesSpringTest {

    private static final String BASE = "org.gregochr.home.archfixtures.web.svc";
    private static final String SPRING = "annotated with <org.springframework.stereotype.Component>";
    private static final String STARTER = "has type <org.gregochr.home.platform.web.spi.ServiceDescriptor>";

    @Test
    void aClassOutsideApiAndConfigMayNotUseSpring() {
        RuleBites.assertRejects(ServiceRules.springOnlyIn(BASE, "api", "config"), SPRING, UsesSpring.class,
            Plain.class);
    }

    @Test
    void theApiAndConfigPackagesMayUseSpring() {
        RuleBites.assertAccepts(ServiceRules.springOnlyIn(BASE, "api", "config"), Controller.class, Wiring.class,
            Plain.class);
    }

    @Test
    void aPackageNotNamedMayNotUseSpring() {
        RuleBites.assertRejects(ServiceRules.springOnlyIn(BASE, "config"), SPRING, Controller.class, Wiring.class);
    }

    @Test
    void aClassOutsideApiAndConfigMayNotTouchTheStartersWebPackage() {
        RuleBites.assertRejects(ServiceRules.starterWebOnlyIn(BASE, "api", "config"), STARTER, UsesStarter.class,
            Plain.class);
    }

    @Test
    void theApiAndConfigPackagesMayTouchTheStartersWebPackage() {
        RuleBites.assertAccepts(ServiceRules.starterWebOnlyIn(BASE, "api", "config"), Controller.class, Wiring.class,
            Plain.class);
    }

    @Test
    void aRuleNeedsAtLeastOnePackage() {
        assertThatThrownBy(() -> ServiceRules.springOnlyIn(BASE)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining(BASE);
        assertThatThrownBy(() -> ServiceRules.starterWebOnlyIn(BASE)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining(BASE);
    }
}
