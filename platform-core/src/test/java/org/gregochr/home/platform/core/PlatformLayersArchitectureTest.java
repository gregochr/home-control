package org.gregochr.home.platform.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.PackageSlices;

/**
 * The layers inside platform-core, and the rule that its packages form no cycle (docs/PLAN.md section 8, H4).
 *
 * <p>Wire encoding sits on top: it reads command and state types and nothing reads it. Commands build on state,
 * liveness and problems. State builds on problems. Time, text and the shared identifiers in the root package are
 * foundations that anything may use. The remaining packages (http, sse, naming, media, json, bind) are independent
 * helpers that no other core package uses; the services, the clients and the starter use them. A new package is in no
 * layer until it is added here, and the rule below that lists every package fails until it is.
 */
@AnalyzeClasses(packages = "org.gregochr.home.platform.core", importOptions = ImportOption.DoNotIncludeTests.class)
class PlatformLayersArchitectureTest {

    private static final String BASE = "org.gregochr.home.platform.core";

    @ArchTest
    static final ArchRule THE_LAYERS_ARE_RESPECTED = layeredArchitecture().consideringAllDependencies()
        .layer("Identifiers").definedBy(BASE)
        .layer("Codec").definedBy(BASE + ".codec..")
        .layer("Command").definedBy(BASE + ".command..")
        .layer("Ramp").definedBy(BASE + ".ramp..")
        .layer("State").definedBy(BASE + ".state..")
        .layer("Liveness").definedBy(BASE + ".liveness..")
        .layer("Problem").definedBy(BASE + ".problem..")
        .layer("Time").definedBy(BASE + ".time..")
        .layer("Text").definedBy(BASE + ".text..")
        .layer("Http").definedBy(BASE + ".http..")
        .layer("Sse").definedBy(BASE + ".sse..")
        .layer("Naming").definedBy(BASE + ".naming..")
        .layer("Media").definedBy(BASE + ".media..")
        .layer("Json").definedBy(BASE + ".json..")
        .layer("Bind").definedBy(BASE + ".bind..")
        .whereLayer("Codec").mayNotBeAccessedByAnyLayer()
        .whereLayer("Command").mayOnlyBeAccessedByLayers("Codec")
        .whereLayer("Ramp").mayOnlyBeAccessedByLayers("Command")
        .whereLayer("State").mayOnlyBeAccessedByLayers("Codec", "Command")
        .whereLayer("Liveness").mayOnlyBeAccessedByLayers("Command")
        .whereLayer("Problem").mayOnlyBeAccessedByLayers("Codec", "Command", "State")
        .whereLayer("Http").mayNotBeAccessedByAnyLayer()
        .whereLayer("Sse").mayNotBeAccessedByAnyLayer()
        .whereLayer("Naming").mayNotBeAccessedByAnyLayer()
        .whereLayer("Media").mayNotBeAccessedByAnyLayer()
        .whereLayer("Json").mayNotBeAccessedByAnyLayer()
        .whereLayer("Bind").mayNotBeAccessedByAnyLayer()
        .because("platform-core is built bottom-up: wire encoding on commands and state, those on problems, "
            + "liveness and time");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE, BASE + ".codec..", BASE + ".command..", BASE + ".ramp..",
            BASE + ".state..", BASE + ".liveness..", BASE + ".problem..", BASE + ".time..", BASE + ".text..",
            BASE + ".http..", BASE + ".sse..", BASE + ".naming..", BASE + ".media..", BASE + ".json..",
            BASE + ".bind..")
        .because("a new package must be added to the layers above, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule RAMP_MATHS_USES_ONLY_THE_JDK = rampMathsUseOnlyTheJdk(BASE + ".ramp..");

    /**
     * The rule for the curve maths, for any package: it depends on itself and the JDK and nothing else.
     *
     * @param rampPackage the package pattern holding the maths
     * @return the rule
     */
    static ArchRule rampMathsUseOnlyTheJdk(String rampPackage) {
        return classes().that().resideInAPackage(rampPackage)
            .should().onlyDependOnClassesThat().resideInAnyPackage(rampPackage, "java..")
            .because("the curve maths is pure and device-free: no Spring, no clock, no other platform package "
                + "(docs/STEP-9.md 2.3)");
    }

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();
}
