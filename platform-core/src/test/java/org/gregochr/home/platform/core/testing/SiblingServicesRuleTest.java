package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.archfixtures.sibling.Clean;
import org.gregochr.home.archfixtures.sibling.Neighbour;
import org.gregochr.home.archfixtures.sibling.Offender;
import org.junit.jupiter.api.Test;

/** {@link ServiceRules#noSiblingServices} fails for a class that reaches another part of the home, and says why. */
class SiblingServicesRuleTest {

    private static final String HUE = "org.gregochr.home.hue";
    private static final String FIXTURES = "org.gregochr.home.archfixtures";
    private static final String NEIGHBOUR = "has type <" + Neighbour.class.getName() + ">";

    @Test
    void aClassThatDependsOnAnotherPartOfTheHomeIsRefused() {
        RuleBites.assertRejects(ServiceRules.noSiblingServices(HUE), NEIGHBOUR, Offender.class);
    }

    @Test
    void aClassThatDependsOnItsOwnBaseOrThePlatformIsAccepted() {
        RuleBites.assertAccepts(ServiceRules.noSiblingServices(FIXTURES), Offender.class, Neighbour.class, Clean.class);
    }

    @Test
    void aClassThatDependsOnlyOnThePlatformIsAcceptedForAnyBase() {
        RuleBites.assertAccepts(ServiceRules.noSiblingServices(HUE), Clean.class);
    }

    @Test
    void thePlatformItselfIsAValidBase() {
        RuleBites.assertRejects(
            ServiceRules.noSiblingServices("org.gregochr.home.platform"), NEIGHBOUR, Offender.class);
    }

    @Test
    void aBaseThatIsNotADirectChildOfTheHomeIsRefused() {
        assertThatThrownBy(() -> ServiceRules.noSiblingServices("org.gregochr.home"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("direct child");
        assertThatThrownBy(() -> ServiceRules.noSiblingServices("org.gregochr.home.hue.api"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("org.gregochr.home.hue.api");
        assertThatThrownBy(() -> ServiceRules.noSiblingServices("org.gregochr.other.hue"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ServiceRules.noSiblingServices("org.gregochr.home."))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
