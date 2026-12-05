package org.gregochr.home.platform.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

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
            "com.fasterxml.jackson.annotation..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule DEPENDS_ON_NO_SERVICE = noClasses()
        .should().dependOnClassesThat()
        .resideInAnyPackage("org.gregochr.home.sonos..", "org.gregochr.home.hue..", "org.gregochr.home.deck..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule NO_STANDARD_STREAMS = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

    @ArchTest
    static final ArchRule NO_GENERIC_EXCEPTIONS = NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;

    @ArchTest
    static final ArchRule NO_JAVA_UTIL_LOGGING = NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

    @ArchTest
    static final ArchRule NO_FIELD_INJECTION = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
}
