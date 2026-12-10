package org.gregochr.home.hue;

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
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.StateStore;

/**
 * Layering rules for hue-service (STEP-3, "Module layout"). Only {@code api} and {@code config} may use Spring,
 * and the {@code bridge} client stands alone. The direction between packages is in
 * {@code HueLayersArchitectureTest}.
 */
@AnalyzeClasses(packages = "org.gregochr.home.hue", importOptions = ImportOption.DoNotIncludeTests.class)
class HueArchitectureTest {

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.hue.api..", "org.gregochr.home.hue.config..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "org.springframework.boot..");

    @ArchTest
    static final ArchRule THE_BRIDGE_CLIENT_USES_ONLY_THE_JDK_JACKSON_SLF4J_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.hue.bridge..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.hue.bridge..", "java..",
            "javax..", "org.slf4j..", "tools.jackson..", "com.fasterxml.jackson.annotation..",
            "org.gregochr.home.platform.core..");

    @ArchTest
    static final ArchRule ONLY_THE_CATALOGUE_SERVICE_AND_THE_WIRING_USE_DEVICE_REPORTS = noClasses()
        .that().resideOutsideOfPackage("org.gregochr.home.hue.config..")
        .and().doNotHaveFullyQualifiedName(CatalogueService.class.getName())
        .should().dependOnClassesThat().haveFullyQualifiedName(DeviceReports.class.getName())
        .because("only the assembler reports what the device layer learns, so one lock can order every publication");

    @ArchTest
    static final ArchRule ONLY_CONFIG_API_AND_COMMAND_USE_THE_COMMAND_QUEUES = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.hue.config..", "org.gregochr.home.hue.api..",
            "org.gregochr.home.hue.command..")
        .should().dependOnClassesThat().haveFullyQualifiedName(CommandQueues.class.getName())
        .because("device state reaches the queues only through DeviceReports, under the service's publication lock");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_THE_STATE_STORE = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.hue.config..", "org.gregochr.home.hue.api..")
        .should().dependOnClassesThat().haveFullyQualifiedName(StateStore.class.getName())
        .because("what a device reports reaches the store only through DeviceReports; only endpoints read it");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.hue.api..", "org.gregochr.home.hue.config..")
        .should().dependOnClassesThat().resideInAPackage("org.gregochr.home.platform.web..");

    @ArchTest
    static final ArchRule NO_SERVICE_DEPENDS_ON_ANOTHER = noClasses()
        .should().dependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos..", "org.gregochr.home.deck..");

    @ArchTest
    static final ArchRule NO_STANDARD_STREAMS = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

    @ArchTest
    static final ArchRule NO_GENERIC_EXCEPTIONS = NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;

    @ArchTest
    static final ArchRule NO_JAVA_UTIL_LOGGING = NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

    @ArchTest
    static final ArchRule NO_FIELD_INJECTION = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
}
