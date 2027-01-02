package org.gregochr.home.hue;

import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.util.Set;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.hue.catalogue.HomeState;
import org.gregochr.home.hue.command.HueCommands;
import org.gregochr.home.hue.command.HueRampPacer;
import org.gregochr.home.hue.command.HueRampWatch;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.testing.ServiceRules;

/**
 * Layering rules for hue-service (STEP-3, "Module layout"). Only {@code api} and {@code config} may use Spring,
 * and the {@code bridge} client stands alone. The rules every device service shares are in
 * {@link ServiceRules} (H6e), and the direction between packages is in {@code HueLayersArchitectureTest}.
 */
@AnalyzeClasses(packages = "org.gregochr.home.hue", importOptions = ImportOption.DoNotIncludeTests.class)
class HueArchitectureTest {

    private static final String BASE = "org.gregochr.home.hue";

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = ServiceRules.springOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule THE_BRIDGE_CLIENT_USES_ONLY_THE_JDK_JACKSON_SLF4J_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.hue.bridge..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.hue.bridge..", "java..",
            "javax..", "org.slf4j..", "tools.jackson..", "com.fasterxml.jackson.annotation..",
            "org.gregochr.home.platform.core..");

    @ArchTest
    static final ArchRule ONLY_THE_CATALOGUE_SERVICE_AND_THE_WIRING_USE_DEVICE_REPORTS =
        ServiceRules.deviceReportsOnlyIn(BASE, CatalogueService.class);

    @ArchTest
    static final ArchRule ONLY_CONFIG_API_AND_HUE_COMMANDS_USE_THE_COMMAND_QUEUES =
        ServiceRules.commandQueuesOnlyIn(BASE, HueCommands.class);

    @ArchTest
    static final ArchRule ONLY_CONFIG_USES_THE_RAMP_RUNNER = ServiceRules.rampRunnerOnlyIn(BASE);

    @ArchTest
    static final ArchRule NO_SERVICE_CLASS_CONSTRUCTS_THE_RAMP_RUNNER =
        ServiceRules.noServiceClassConstructsTheRampRunner(BASE);

    @ArchTest
    static final ArchRule ONLY_CONFIG_SUPPLIES_THE_RAMP_PACER = ServiceRules.onlyTheseDependOn(RampPacer.class, BASE,
        Set.of(HueRampPacer.class), Set.of("config"),
        "the pacer is wired in one place, where the starter and a reader find it; only its own class implements it");

    @ArchTest
    static final ArchRule ONLY_CONFIG_SUPPLIES_THE_RAMP_WATCH = ServiceRules.onlyTheseDependOn(RampWatch.class, BASE,
        Set.of(HueRampWatch.class), Set.of("config"),
        "the watch is wired in one place, where the starter and a reader find it; only its own class implements it");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_THE_STATE_STORE = ServiceRules.stateStoreOnlyIn(BASE);

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE =
        ServiceRules.starterWebOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule NO_SERVICE_DEPENDS_ON_ANOTHER = ServiceRules.noSiblingServices(BASE);

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();

    /** Only {@code of(Said)} makes a reported state, so no code can say what is unknown beside the members. */
    @ArchTest
    static final ArchRule ONLY_A_STATE_ITSELF_CALLS_ITS_CONSTRUCTOR = noClasses()
        .that().doNotBelongToAnyOf(GroupState.class, HomeState.class)
        .should().callConstructorWhere(target(owner(equivalentTo(GroupState.class)
            .or(equivalentTo(HomeState.class)))));
}
