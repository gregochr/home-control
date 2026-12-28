package org.gregochr.home.platform.client;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.PackageSlices;
import org.gregochr.home.platform.core.testing.ServiceRules;

/**
 * What platform-client may import and how its packages depend on each other (docs/PLAN.md section 8, STEP-13 section
 * 3). It is a library for any client, so it names no client, no service and no framework.
 */
@AnalyzeClasses(packages = "org.gregochr.home.platform.client", importOptions = ImportOption.DoNotIncludeTests.class)
class ClientArchitectureTest {

    private static final String BASE = "org.gregochr.home.platform.client";

    @ArchTest
    static final ArchRule THE_LIBRARY_USES_ONLY_THE_JDK_JACKSON_SLF4J_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage(BASE + "..")
        .should().onlyDependOnClassesThat(resideInAnyPackage(BASE + "..", "java..", "tools.jackson..",
            "org.slf4j..", "org.gregochr.home.platform.core.."))
        .because("a client uses it, so it brings in nothing but what every client already has (STEP-13, 3)");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE + ".follow..")
        .because("a new package must be given its place here, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();
}
