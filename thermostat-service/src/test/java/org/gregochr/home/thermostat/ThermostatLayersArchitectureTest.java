package org.gregochr.home.thermostat;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.PackageSlices;

/**
 * The layers inside thermostat-service, and the rule that its packages form no cycle (docs/PLAN.md section 8, H4).
 *
 * <p>From the top: {@code config} wires everything and nothing uses it. {@code api} is the HTTP face and reaches the
 * rest only through {@code command} and {@code zone}, never the device. {@code command} turns a request into device
 * calls. {@code zone} holds the resource names, the reported-state projection and the catalogue, and reads the
 * device. {@code device} is the simulation and depends on no other thermostat package. A package that is not listed
 * is in no layer, so the rule that lists every package fails until its direction is decided here.
 */
@AnalyzeClasses(packages = "org.gregochr.home.thermostat", importOptions = ImportOption.DoNotIncludeTests.class)
class ThermostatLayersArchitectureTest {

    private static final String BASE = "org.gregochr.home.thermostat";

    @ArchTest
    static final ArchRule THE_LAYERS_ARE_RESPECTED = layeredArchitecture().consideringAllDependencies()
        .layer("Config").definedBy(BASE + ".config..")
        .layer("Api").definedBy(BASE + ".api..")
        .layer("Command").definedBy(BASE + ".command..")
        .layer("Zone").definedBy(BASE + ".zone..")
        .layer("Device").definedBy(BASE + ".device..")
        .whereLayer("Config").mayNotBeAccessedByAnyLayer()
        .whereLayer("Api").mayOnlyBeAccessedByLayers("Config")
        .whereLayer("Command").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Zone").mayOnlyBeAccessedByLayers("Api", "Command", "Config")
        .whereLayer("Device").mayOnlyBeAccessedByLayers("Command", "Zone", "Config")
        .because("config wires, api answers HTTP, command and zone hold the behaviour, and only they and the "
            + "wiring touch the device");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE + ".config..", BASE + ".api..", BASE + ".command..",
            BASE + ".zone..", BASE + ".device..")
        .because("a new package must be added to the layers above, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();
}
