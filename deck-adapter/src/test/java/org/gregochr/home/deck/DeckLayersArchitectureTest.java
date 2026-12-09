package org.gregochr.home.deck;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.PackageSlices;

/**
 * The layers inside deck-adapter, the rule that its packages form no cycle, and the client rules (docs/PLAN.md
 * section 8, H4).
 *
 * <p>From the top: {@code config} wires everything and nothing uses it. {@code api} is the loopback admin face and
 * reads the projection and the push status. {@code deck} projects the mirrored device state into Companion
 * variables, and {@code companion} pushes them; neither knows the other. {@code events} follows the services' event
 * streams and keeps the mirror. The finer rules in {@code DeckArchitectureTest} say what each package may import.
 *
 * <p>The adapter is a client. It talks to the services over HTTP, so it may use {@code platform-core} and the
 * starter's public wiring (the root package and {@code spi}) and nothing the services own or the starter keeps
 * internal. The pom check that matches this is the enforcer's banned-dependency rule in this module's pom.
 */
@AnalyzeClasses(packages = "org.gregochr.home.deck", importOptions = ImportOption.DoNotIncludeTests.class)
class DeckLayersArchitectureTest {

    private static final String BASE = "org.gregochr.home.deck";
    private static final String STARTER = "org.gregochr.home.platform.web";

    @ArchTest
    static final ArchRule THE_LAYERS_ARE_RESPECTED = layeredArchitecture().consideringAllDependencies()
        .layer("Config").definedBy(BASE + ".config..")
        .layer("Api").definedBy(BASE + ".api..")
        .layer("Deck").definedBy(BASE + ".deck..")
        .layer("Companion").definedBy(BASE + ".companion..")
        .layer("Events").definedBy(BASE + ".events..")
        .whereLayer("Config").mayNotBeAccessedByAnyLayer()
        .whereLayer("Api").mayOnlyBeAccessedByLayers("Config")
        .whereLayer("Deck").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Companion").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Events").mayOnlyBeAccessedByLayers("Deck", "Config")
        .because("config wires, api answers HTTP, deck and companion are independent, and the mirror in events "
            + "feeds the projection only");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE + ".config..", BASE + ".api..", BASE + ".deck..", BASE + ".companion..",
            BASE + ".events..")
        .because("a new package must be added to the layers above, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();

    @ArchTest
    static final ArchRule A_CLIENT_USES_ONLY_THE_PLATFORMS_PUBLIC_PARTS = classes()
        .that().resideInAPackage(BASE + "..")
        .should().onlyDependOnClassesThat().resideInAnyPackage(BASE + "..", "java..", "org.slf4j..",
            "tools.jackson..", "com.fasterxml.jackson.annotation..", "org.springframework..",
            "org.gregochr.home.platform.core..", STARTER, STARTER + ".spi..")
        .because("a client depends on platform-core and the starter's public wiring, never on a service or on the "
            + "starter's internals");
}
