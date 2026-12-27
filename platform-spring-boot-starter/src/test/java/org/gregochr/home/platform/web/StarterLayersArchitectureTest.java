package org.gregochr.home.platform.web;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.PackageSlices;

/**
 * The layers inside the starter, and the rule that its packages form no cycle (docs/PLAN.md section 8, H4).
 *
 * <p>The root package holds the auto-configurations and the properties that wire the rest, so nothing in the starter
 * uses it. {@code lifecycle} drives the shutdown of the queues and the event sessions. {@code endpoint} is the {@code
 * /v1} controllers, built on the request {@code filter}s, the {@code problem} mapping and the {@code sse} sessions.
 * {@code health} and {@code openapi} read only the {@code spi} types a service provides. {@code env} is run by Boot
 * before the context exists and nothing uses it. {@code bind} is opt-in: an app asks for its listeners, so nothing in
 * the starter may use it (no auto-configuration can turn it on for every service). A package that is not listed is in
 * no layer, so the rule that lists every package fails until its direction is decided here.
 */
@AnalyzeClasses(packages = "org.gregochr.home.platform.web", importOptions = ImportOption.DoNotIncludeTests.class)
class StarterLayersArchitectureTest {

    private static final String BASE = "org.gregochr.home.platform.web";

    @ArchTest
    static final ArchRule THE_LAYERS_ARE_RESPECTED = layeredArchitecture().consideringAllDependencies()
        .layer("Wiring").definedBy(BASE)
        .layer("Lifecycle").definedBy(BASE + ".lifecycle..")
        .layer("Endpoint").definedBy(BASE + ".endpoint..")
        .layer("Health").definedBy(BASE + ".health..")
        .layer("Openapi").definedBy(BASE + ".openapi..")
        .layer("Filter").definedBy(BASE + ".filter..")
        .layer("Problem").definedBy(BASE + ".problem..")
        .layer("Sse").definedBy(BASE + ".sse..")
        .layer("Spi").definedBy(BASE + ".spi..")
        .layer("Env").definedBy(BASE + ".env..")
        .layer("Bind").definedBy(BASE + ".bind..")
        .whereLayer("Wiring").mayNotBeAccessedByAnyLayer()
        .whereLayer("Env").mayNotBeAccessedByAnyLayer()
        .whereLayer("Bind").mayNotBeAccessedByAnyLayer()
        .whereLayer("Lifecycle").mayOnlyBeAccessedByLayers("Wiring")
        .whereLayer("Health").mayOnlyBeAccessedByLayers("Wiring")
        .whereLayer("Openapi").mayOnlyBeAccessedByLayers("Wiring")
        .whereLayer("Endpoint").mayOnlyBeAccessedByLayers("Wiring", "Lifecycle")
        .whereLayer("Filter").mayOnlyBeAccessedByLayers("Wiring", "Endpoint")
        .whereLayer("Problem").mayOnlyBeAccessedByLayers("Wiring", "Endpoint", "Filter")
        .whereLayer("Sse").mayOnlyBeAccessedByLayers("Wiring", "Endpoint", "Lifecycle")
        .whereLayer("Spi").mayOnlyBeAccessedByLayers("Wiring", "Endpoint", "Health", "Openapi")
        .because("the auto-configurations wire the controllers, filters and lifecycle, which build on the problem "
            + "mapping and the event sessions; the spi types are all a service has to provide");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE, BASE + ".lifecycle..", BASE + ".endpoint..", BASE + ".health..",
            BASE + ".openapi..", BASE + ".filter..", BASE + ".problem..", BASE + ".sse..", BASE + ".spi..",
            BASE + ".env..", BASE + ".bind..")
        .because("a new package must be added to the layers above, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();
}
