package org.gregochr.home.platform.web;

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
import org.junit.jupiter.api.Tag;

/**
 * Layering rules for the starter: it adapts platform-core to Spring MVC and Boot, so it may depend on core, the JDK,
 * SLF4J, Jackson, the servlet API and Spring, and on nothing a device service owns (docs/PLAN.md section 2).
 */
@Tag("spring")
@AnalyzeClasses(packages = "org.gregochr.home.platform.web", importOptions = ImportOption.DoNotIncludeTests.class)
class StarterArchitectureTest {

    private static final String PLATFORM_OPEN_API = "org.gregochr.home.platform.web.openapi.PlatformOpenApi";
    private static final String OPEN_API_CONFIGURATION =
        "org.gregochr.home.platform.web.HomePlatformServiceAutoConfiguration$OpenApiConfiguration";

    @ArchTest
    static final ArchRule DEPENDS_ONLY_ON_ALLOWED_PACKAGES = classes()
        .that().resideInAPackage("org.gregochr.home.platform.web..")
        .and().doNotHaveFullyQualifiedName(PLATFORM_OPEN_API)
        .and().doNotHaveFullyQualifiedName(OPEN_API_CONFIGURATION)
        .should().onlyDependOnClassesThat()
        .resideInAnyPackage("org.gregochr.home.platform.core..", "org.gregochr.home.platform.web..", "java..",
            "org.slf4j..", "tools.jackson..", "com.fasterxml.jackson.annotation..", "org.springframework..",
            "jakarta.servlet..")
        .allowEmptyShould(true);

    /** Only the OpenAPI customiser (an optional dependency, present in tests and not at run time) may use springdoc. */
    @ArchTest
    static final ArchRule ONLY_THE_OPEN_API_CUSTOMISER_DEPENDS_ON_SPRINGDOC = classes()
        .that().haveFullyQualifiedName(PLATFORM_OPEN_API)
        .or().haveFullyQualifiedName(OPEN_API_CONFIGURATION)
        .should().onlyDependOnClassesThat()
        .resideInAnyPackage("org.gregochr.home.platform.core..", "org.gregochr.home.platform.web..", "java..",
            "org.slf4j..", "tools.jackson..", "com.fasterxml.jackson.annotation..", "org.springframework..",
            "jakarta.servlet..", "io.swagger.v3.oas.models..", "org.springdoc.core.customizers..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule DEPENDS_ON_NO_SERVICE = noClasses()
        .should().dependOnClassesThat()
        .resideInAnyPackage("org.gregochr.home.sonos..", "org.gregochr.home.hue..", "org.gregochr.home.deck..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule CORE_DOES_NOT_DEPEND_ON_THE_STARTER = noClasses()
        .that().resideInAPackage("org.gregochr.home.platform.core..")
        .should().dependOnClassesThat().resideInAPackage("org.gregochr.home.platform.web..")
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
