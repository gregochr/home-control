package org.gregochr.home.hue;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.PackageSlices;

/**
 * The layers inside hue-service, and the rule that its packages form no cycle (docs/PLAN.md section 8, H4).
 *
 * <p>From the top: {@code config} wires everything and nothing uses it. {@code api} is the HTTP face and reaches
 * the rest only through {@code command} and {@code catalogue}, never the bridge client. {@code command} turns a
 * request into bridge calls and reads the catalogue. {@code catalogue} holds the discovered rooms, zones, scenes and
 * lights and reads the bridge. {@code bridge} is the client and depends on no other hue package. The
 * application class lives in {@code config}, and the root package holds no class. A package that is not listed is in
 * no layer, so the rule that lists every package fails until its direction is decided here.
 */
@AnalyzeClasses(packages = "org.gregochr.home.hue", importOptions = ImportOption.DoNotIncludeTests.class)
class HueLayersArchitectureTest {

    private static final String BASE = "org.gregochr.home.hue";

    @ArchTest
    static final ArchRule THE_LAYERS_ARE_RESPECTED = layeredArchitecture().consideringAllDependencies()
        .layer("Config").definedBy(BASE + ".config..")
        .layer("Api").definedBy(BASE + ".api..")
        .layer("Command").definedBy(BASE + ".command..")
        .layer("Catalogue").definedBy(BASE + ".catalogue..")
        .layer("Bridge").definedBy(BASE + ".bridge..")
        .whereLayer("Config").mayNotBeAccessedByAnyLayer()
        .whereLayer("Api").mayOnlyBeAccessedByLayers("Config")
        .whereLayer("Command").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Catalogue").mayOnlyBeAccessedByLayers("Api", "Command", "Config")
        .whereLayer("Bridge").mayOnlyBeAccessedByLayers("Command", "Catalogue", "Config")
        .because("config wires, api answers HTTP, command and catalogue hold the behaviour, and only they and the "
            + "wiring touch the bridge client");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE + ".config..", BASE + ".api..", BASE + ".command..",
            BASE + ".catalogue..", BASE + ".bridge..")
        .because("a new package must be added to the layers above, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();
}
