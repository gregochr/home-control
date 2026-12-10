package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.gregochr.home.archfixtures.service.Assembler;
import org.gregochr.home.archfixtures.service.Helper;
import org.gregochr.home.archfixtures.service.Neutral;
import org.gregochr.home.archfixtures.service.PartUser;
import org.gregochr.home.archfixtures.service.QueuesHolder;
import org.gregochr.home.archfixtures.service.ReportsHolder;
import org.gregochr.home.archfixtures.service.StoreHolder;
import org.gregochr.home.archfixtures.service.Target;
import org.gregochr.home.archfixtures.service.api.Endpoint;
import org.gregochr.home.archfixtures.service.command.Runner;
import org.gregochr.home.archfixtures.service.command.StrayRunner;
import org.gregochr.home.archfixtures.service.command.SupplierFieldRunner;
import org.gregochr.home.archfixtures.service.command.SupplierParameterRunner;
import org.gregochr.home.archfixtures.service.config.Wiring;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.StateStore;
import org.junit.jupiter.api.Test;

/**
 * The rules that keep a service's publication path in one place ({@link ServiceRules#deviceReportsOnlyIn},
 * {@code commandQueuesOnlyIn}, {@code stateStoreOnlyIn} and {@code onlyTheseDependOn}) each fail for a class that
 * breaks them, and pass for the packages and classes they allow.
 */
class PublicationRulesBiteTest {

    private static final String BASE = "org.gregochr.home.archfixtures.service";
    private static final String REPORTS = "has type <" + DeviceReports.class.getName() + ">";
    private static final String QUEUES = "has type <" + CommandQueues.class.getName() + ">";
    private static final String TYPE_ARGUMENT = "with type argument depending on <" + CommandQueues.class.getName()
        + ">";
    private static final String STORE = "has type <" + StateStore.class.getName() + ">";

    @Test
    void aClassOutsideTheAssemblerAndTheWiringMayNotDependOnDeviceReports() {
        RuleBites.assertRejects(ServiceRules.deviceReportsOnlyIn(BASE, Assembler.class), REPORTS, ReportsHolder.class,
            Assembler.class, Wiring.class);
    }

    @Test
    void aClassNestedInTheAssemblerIsNotTheAssemblerAndMayNotDependOnDeviceReports() {
        RuleBites.assertRejects(
            ServiceRules.deviceReportsOnlyIn(BASE, Assembler.class), REPORTS, Assembler.Nested.class,
            Assembler.class, Wiring.class);
    }

    @Test
    void theAssemblerAndTheWiringMayDependOnDeviceReportsAndAnEndpointMayNot() {
        RuleBites.assertAccepts(ServiceRules.deviceReportsOnlyIn(BASE, Assembler.class), Assembler.class, Wiring.class,
            Neutral.class);
        RuleBites.assertRejects(ServiceRules.deviceReportsOnlyIn(BASE, Assembler.class), REPORTS, ReportsHolder.class);
    }

    @Test
    void anAssemblerOutsideTheServiceIsRefusedWhenTheRuleIsBuilt() {
        assertThatThrownBy(() -> ServiceRules.deviceReportsOnlyIn("org.gregochr.home.hue", Assembler.class))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(Assembler.class.getName());
    }

    @Test
    void aClassOutsideConfigApiAndTheCommandsClassMayNotDependOnTheCommandQueues() {
        RuleBites.assertRejects(ServiceRules.commandQueuesOnlyIn(BASE, Runner.class), QUEUES, QueuesHolder.class,
            Wiring.class, Endpoint.class, Runner.class);
    }

    @Test
    void anotherRunnerOfTheCommandPackageMayNotRegainTheQueues() {
        RuleBites.assertRejects(ServiceRules.commandQueuesOnlyIn(BASE, Runner.class), QUEUES, StrayRunner.class,
            Wiring.class, Endpoint.class, Runner.class);
    }

    @Test
    void aRunnerThatHoldsTheQueuesOnlyAsATypeArgumentOfAFieldMayNotDependOnThem() {
        RuleBites.assertRejects(ServiceRules.commandQueuesOnlyIn(BASE, Runner.class), TYPE_ARGUMENT,
            SupplierFieldRunner.class, Wiring.class, Runner.class);
    }

    @Test
    void aRunnerThatTakesTheQueuesOnlyAsATypeArgumentOfAParameterMayNotDependOnThem() {
        RuleBites.assertRejects(ServiceRules.commandQueuesOnlyIn(BASE, Runner.class), TYPE_ARGUMENT,
            SupplierParameterRunner.class, Wiring.class, Runner.class);
    }

    @Test
    void aClassNestedInTheCommandsClassMayNotDependOnTheCommandQueues() {
        RuleBites.assertRejects(ServiceRules.commandQueuesOnlyIn(BASE, Runner.class), QUEUES, Runner.Nested.class,
            Wiring.class, Runner.class);
    }

    @Test
    void theCommandsClassMustBeInsideTheBase() {
        assertThatThrownBy(() -> ServiceRules.commandQueuesOnlyIn("org.gregochr.home.hue", Runner.class))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(Runner.class.getName());
    }

    @Test
    void configApiAndTheCommandsClassMayDependOnTheCommandQueues() {
        RuleBites.assertAccepts(ServiceRules.commandQueuesOnlyIn(BASE, Runner.class), Wiring.class, Endpoint.class,
            Runner.class, Neutral.class);
    }

    @Test
    void aClassOutsideApiAndConfigMayNotDependOnTheStateStore() {
        RuleBites.assertRejects(ServiceRules.stateStoreOnlyIn(BASE), STORE, StoreHolder.class, Wiring.class,
            Endpoint.class);
    }

    @Test
    void apiAndConfigMayDependOnTheStateStore() {
        RuleBites.assertAccepts(ServiceRules.stateStoreOnlyIn(BASE), Wiring.class, Endpoint.class, Neutral.class);
    }

    @Test
    void aNamedClassMayDependOnTheTargetButNotItsNestedClass() {
        var rule = ServiceRules.onlyTheseDependOn(Target.class, BASE, Set.of(Helper.class), Set.of("config"),
            "a test");

        RuleBites.assertAccepts(rule, Helper.class, Wiring.class, Neutral.class);
        RuleBites.assertRejects(rule, "has type <" + Target.class.getName() + ">", Helper.Inner.class, Helper.class,
            Wiring.class);
    }

    @Test
    void aNestedTypeOfTheTargetCountsAsTheTarget() {
        var rule = ServiceRules.onlyTheseDependOn(Target.class, BASE, Set.of(), Set.of("config"), "a test");

        RuleBites.assertRejects(rule, "has type <" + Target.Part.class.getName() + ">", PartUser.class, Wiring.class);
    }

    @Test
    void aClassNamedAsAllowedMustBeInsideTheBase() {
        assertThatThrownBy(() -> ServiceRules.onlyTheseDependOn(Target.class, "org.gregochr.home.hue",
            Set.of(Helper.class), Set.of("config"), "a test"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(Helper.class.getName());
    }

    @Test
    void aRuleNeedsAtLeastOnePackage() {
        assertThatThrownBy(() -> ServiceRules.onlyTheseDependOn(Target.class, BASE, Set.of(), Set.of(), "a test"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(BASE);
    }
}
