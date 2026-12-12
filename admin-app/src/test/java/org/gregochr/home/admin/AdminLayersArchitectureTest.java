package org.gregochr.home.admin;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.http.BaseUrl;
import org.gregochr.home.platform.core.testing.ClientRules;
import org.gregochr.home.platform.core.testing.PackageSlices;
import org.gregochr.home.platform.core.testing.ServiceRules;

/**
 * The layers inside admin-app, what each package may import, the rule that its packages form no cycle, and the client
 * rules (STEP-8, "Module layout").
 *
 * <p>From the top: {@code config} wires everything and nothing uses it. {@code api} answers HTTP and is used by
 * {@code config} only. {@code view} holds every display rule and reads only the records of {@code read}.
 * {@code client} reads the services over HTTP, through {@code settings} and into {@code read}. {@code read} and
 * {@code settings} are plain data and rules.
 *
 * <p>The app is a client: it may use {@code platform-core} and the starter's public wiring, plus the extra
 * packages of its web layer (the Mustache compiler, the servlet API, and Tomcat for the bound-address check), and
 * nothing the services own or the starter keeps internal.
 */
@AnalyzeClasses(packages = "org.gregochr.home.admin", importOptions = ImportOption.DoNotIncludeTests.class)
class AdminLayersArchitectureTest {

    private static final String BASE = "org.gregochr.home.admin";

    @ArchTest
    static final ArchRule THE_LAYERS_ARE_RESPECTED = layeredArchitecture().consideringAllDependencies()
        .layer("Config").definedBy(BASE + ".config..")
        .layer("Api").definedBy(BASE + ".api..")
        .layer("View").definedBy(BASE + ".view..")
        .layer("Client").definedBy(BASE + ".client..")
        .layer("Read").definedBy(BASE + ".read..")
        .layer("Settings").definedBy(BASE + ".settings..")
        .whereLayer("Config").mayNotBeAccessedByAnyLayer()
        .whereLayer("Api").mayOnlyBeAccessedByLayers("Config")
        .whereLayer("View").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Client").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Read").mayOnlyBeAccessedByLayers("View", "Client", "Api", "Config")
        .whereLayer("Settings").mayOnlyBeAccessedByLayers("Client", "Api", "Config")
        .because("config wires, api answers HTTP, view holds the display rules, client reads the services, and read "
            + "and settings are plain data");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE + ".config..", BASE + ".api..", BASE + ".view..", BASE + ".client..",
            BASE + ".read..", BASE + ".settings..")
        .because("a new package must be added to the layers above, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = ServiceRules.springOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE =
        ServiceRules.starterWebOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule SETTINGS_USE_ONLY_THE_JDK_AND_THE_BASE_URL_CHECK = classes()
        .that().resideInAPackage(BASE + ".settings..")
        .should().onlyDependOnClassesThat(resideInAnyPackage(BASE + ".settings..", "java..")
            .or(equivalentTo(BaseUrl.class)))
        .because("the settings are plain rules over text; the module table lists exactly these");

    @ArchTest
    static final ArchRule READ_USES_ONLY_THE_JDK_JACKSON_AND_TWO_PARTS_OF_PLATFORM_CORE = classes()
        .that().resideInAPackage(BASE + ".read..")
        .should().onlyDependOnClassesThat(resideInAnyPackage(BASE + ".read..", "java..", "tools.jackson..",
            "org.gregochr.home.platform.core.json..").or(equivalentTo(ResourceKey.class)))
        .because("the readers are tolerant readers of the wire, never of the services' own state types");

    @ArchTest
    static final ArchRule VIEW_USES_ONLY_THE_JDK_AND_THE_READ_RECORDS = classes()
        .that().resideInAPackage(BASE + ".view..")
        .should().onlyDependOnClassesThat(resideInAnyPackage(BASE + ".view..", BASE + ".read..", "java.."))
        .because("every display rule is plain Java over the read records, so the gates measure it");

    @ArchTest
    static final ArchRule CLIENT_USES_ONLY_THE_JDK_JACKSON_SLF4J_AND_TWO_PARTS_OF_PLATFORM_CORE = classes()
        .that().resideInAPackage(BASE + ".client..")
        .should().onlyDependOnClassesThat(resideInAnyPackage(BASE + ".client..", BASE + ".read..",
            BASE + ".settings..", "java..", "tools.jackson..", "org.slf4j..",
            "org.gregochr.home.platform.core.http..", "org.gregochr.home.platform.core.json..",
            "org.gregochr.home.platform.core.media.."))
        .because("the client is plain Java over the JDK HTTP client; the module table lists exactly these");

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();

    @ArchTest
    static final ArchRule ONLY_THE_BOUND_ADDRESS_LISTENER_TOUCHES_TOMCAT = noClasses()
        .that().haveNameNotMatching(".*\\.config\\.BoundAddressListener.*")
        .should().dependOnClassesThat(resideInAnyPackage("org.apache.catalina..", "org.apache.coyote.."))
        .because("the bound-address check is the one place that reads the container's own address; nothing else may "
            + "reach into Tomcat");

    @ArchTest
    static final ArchRule A_CLIENT_USES_ONLY_THE_PLATFORMS_PUBLIC_PARTS_AND_ITS_OWN_WEB_PACKAGES =
        ClientRules.onlyThePlatformsPublicParts(BASE, "com.samskivert.mustache..", "jakarta.servlet..",
            "org.apache.catalina..", "org.apache.coyote..");
}
