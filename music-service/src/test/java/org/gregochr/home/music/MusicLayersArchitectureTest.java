package org.gregochr.home.music;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.PackageSlices;

/**
 * The layers inside music-service, and no cycle (docs/PLAN.md section 8). From the top: {@code config} wires;
 * {@code api} is the HTTP face; {@code library} holds the file and the list; {@code apple} asks Apple; {@code provider}
 * says what each source of music can do and depends on no other package of the service.
 */
@AnalyzeClasses(packages = "org.gregochr.home.music", importOptions = ImportOption.DoNotIncludeTests.class)
class MusicLayersArchitectureTest {

    private static final String BASE = "org.gregochr.home.music";

    @ArchTest
    static final ArchRule THE_LAYERS_ARE_RESPECTED = layeredArchitecture().consideringAllDependencies()
        .layer("Config").definedBy(BASE + ".config..")
        .layer("Api").definedBy(BASE + ".api..")
        .layer("Library").definedBy(BASE + ".library..")
        .layer("Apple").definedBy(BASE + ".apple..")
        .layer("Provider").definedBy(BASE + ".provider..")
        .whereLayer("Config").mayNotBeAccessedByAnyLayer()
        .whereLayer("Api").mayOnlyBeAccessedByLayers("Config")
        .whereLayer("Library").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Apple").mayOnlyBeAccessedByLayers("Config")
        .whereLayer("Provider").mayOnlyBeAccessedByLayers("Library", "Apple", "Api", "Config")
        .because("config wires, api answers HTTP, library holds the list, apple asks Apple behind provider's "
            + "interfaces");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE + ".config..", BASE + ".api..", BASE + ".library..", BASE + ".apple..",
            BASE + ".provider..")
        .because("a new package must be added to the layers above, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();
}
