package org.gregochr.home.platform.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.ServiceRules;

/**
 * Layering rules for platform-core: it is shared by every service and stays Spring-free, so it may depend only on
 * itself, the JDK, SLF4J and Jackson (Spring Boot 4 uses Jackson 3, {@code tools.jackson}; only the annotations
 * still live in {@code com.fasterxml.jackson.annotation}). See docs/PLAN.md section 2.
 */
@AnalyzeClasses(packages = "org.gregochr.home.platform.core", importOptions = ImportOption.DoNotIncludeTests.class)
class PlatformArchitectureTest {

    @ArchTest
    static final ArchRule DEPENDS_ONLY_ON_ALLOWED_PACKAGES = classes()
        .that().resideInAPackage("org.gregochr.home.platform.core..")
        .should().onlyDependOnClassesThat()
        .resideInAnyPackage("org.gregochr.home.platform.core..", "java..", "org.slf4j..", "tools.jackson..",
            "com.fasterxml.jackson.annotation..");

    @ArchTest
    static final ArchRule DEPENDS_ON_NO_SERVICE = ServiceRules.noSiblingServices("org.gregochr.home.platform");

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();
}
