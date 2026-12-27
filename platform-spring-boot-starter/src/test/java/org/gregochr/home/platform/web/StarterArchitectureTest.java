package org.gregochr.home.platform.web;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.testing.ServiceRules;
import org.junit.jupiter.api.Tag;

/**
 * Layering rules for the starter: it adapts platform-core to Spring MVC and Boot, so it may depend on core, the JDK,
 * SLF4J, Jackson, the servlet API and Spring, and on nothing a device service owns (docs/PLAN.md section 2).
 */
@Tag("spring")
@AnalyzeClasses(packages = "org.gregochr.home.platform.web", importOptions = ImportOption.DoNotIncludeTests.class)
class StarterArchitectureTest {

    private static final String BOUND_ADDRESS_LISTENER =
        "org.gregochr.home.platform.web.bind.BoundAddressListener";
    private static final String RAMP_OPEN_API = "org.gregochr.home.platform.web.openapi.RampOpenApi";
    private static final String PLATFORM_OPEN_API = "org.gregochr.home.platform.web.openapi.PlatformOpenApi";
    private static final String RAMP_CONFIGURATION =
        "org.gregochr.home.platform.web.HomePlatformServiceAutoConfiguration$RampConfiguration";
    private static final String OPEN_API_CONFIGURATION =
        "org.gregochr.home.platform.web.HomePlatformServiceAutoConfiguration$OpenApiConfiguration";

    @ArchTest
    static final ArchRule DEPENDS_ONLY_ON_ALLOWED_PACKAGES = classes()
        .that().resideInAPackage("org.gregochr.home.platform.web..")
        .and().doNotHaveFullyQualifiedName(PLATFORM_OPEN_API)
        .and().doNotHaveFullyQualifiedName(RAMP_OPEN_API)
        .and().doNotHaveFullyQualifiedName(OPEN_API_CONFIGURATION)
        .and().doNotHaveFullyQualifiedName(BOUND_ADDRESS_LISTENER)
        .should().onlyDependOnClassesThat()
        .resideInAnyPackage("org.gregochr.home.platform.core..", "org.gregochr.home.platform.web..", "java..",
            "org.slf4j..", "tools.jackson..", "com.fasterxml.jackson.annotation..", "org.springframework..",
            "jakarta.servlet..");

    /**
     * Only the OpenAPI customiser and its ramp helper (an optional dependency, present in tests and not at run time)
     * may use springdoc.
     */
    @ArchTest
    static final ArchRule ONLY_THE_OPEN_API_CUSTOMISER_DEPENDS_ON_SPRINGDOC = classes()
        .that().haveFullyQualifiedName(PLATFORM_OPEN_API)
        .or().haveFullyQualifiedName(RAMP_OPEN_API)
        .or().haveFullyQualifiedName(OPEN_API_CONFIGURATION)
        .should().onlyDependOnClassesThat()
        .resideInAnyPackage("org.gregochr.home.platform.core..", "org.gregochr.home.platform.web..", "java..",
            "org.slf4j..", "tools.jackson..", "com.fasterxml.jackson.annotation..", "org.springframework..",
            "jakarta.servlet..", "io.swagger.v3.oas.models..", "org.springdoc.core.customizers..");

    /** The bound-address check reads the connector's own address, so it alone may reach into Tomcat. */
    @ArchTest
    static final ArchRule ONLY_THE_BOUND_ADDRESS_LISTENER_DEPENDS_ON_TOMCAT = classes()
        .that().haveFullyQualifiedName(BOUND_ADDRESS_LISTENER)
        .should().onlyDependOnClassesThat()
        .resideInAnyPackage("org.gregochr.home.platform.core..", "org.gregochr.home.platform.web..", "java..",
            "org.springframework..", "org.apache.catalina..", "org.apache.coyote..");

    /** Only the auto-configuration builds the ramp runner, and only when the service supplies a pacer. */
    @ArchTest
    static final ArchRule ONLY_THE_AUTO_CONFIGURATION_CONSTRUCTS_THE_RAMP_RUNNER = onlyTheAutoConfigurationBuilds();

    static ArchRule onlyTheAutoConfigurationBuilds() {
        return noClasses().that().doNotHaveFullyQualifiedName(RAMP_CONFIGURATION)
            .should().callConstructor(RampRunner.class, CommandQueues.class, QueueDependencies.class,
                RampPacer.class, RampWatch.class)
            .because("the ramp runner exists only when the service supplies a pacer, and the starter alone builds it");
    }

    @ArchTest
    static final ArchRule DEPENDS_ON_NO_SERVICE = ServiceRules.noSiblingServices("org.gregochr.home.platform");

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();
}
