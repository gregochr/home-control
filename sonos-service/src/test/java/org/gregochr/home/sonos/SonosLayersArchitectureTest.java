package org.gregochr.home.sonos;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.PackageSlices;

/**
 * The layers inside sonos-service, and the rule that its packages form no cycle (docs/PLAN.md section 8, H4).
 *
 * <p>From the top: {@code config} wires everything and nothing uses it. {@code api} is the HTTP face and reaches the
 * rest only through {@code command} and {@code room}. {@code command} runs transport sequences under the household
 * locks against the {@code room} state. {@code room} holds the topology and reported state. {@code upnp.link} and
 * {@code upnp} are the speaker client, which only the wiring reaches. {@code device} is the seam the client
 * implements and {@code command} and {@code room} call; {@code api} never reaches it, and it uses none of them. The
 * application class lives in {@code config}, and the root package holds no class. A package that is not listed is in
 * no layer, so the rule that lists every package fails until its direction is decided here. {@code relay} is the radio
 * relay engine: it uses none of the others, {@code upnp} implements its upstream port and only the wiring makes it.
 */
@AnalyzeClasses(packages = "org.gregochr.home.sonos", importOptions = ImportOption.DoNotIncludeTests.class)
class SonosLayersArchitectureTest {

    private static final String BASE = "org.gregochr.home.sonos";

    @ArchTest
    static final ArchRule THE_LAYERS_ARE_RESPECTED = layeredArchitecture().consideringAllDependencies()
        .layer("Config").definedBy(BASE + ".config..")
        .layer("Api").definedBy(BASE + ".api..")
        .layer("Command").definedBy(BASE + ".command..")
        .layer("Art").definedBy(BASE + ".art..")
        .layer("Room").definedBy(BASE + ".room..")
        .layer("Relay").definedBy(BASE + ".relay..")
        .layer("Link").definedBy(BASE + ".upnp.link..")
        .layer("Upnp").definedBy(BASE + ".upnp")
        .layer("Device").definedBy(BASE + ".device..")
        .whereLayer("Config").mayNotBeAccessedByAnyLayer()
        .whereLayer("Api").mayOnlyBeAccessedByLayers("Config")
        .whereLayer("Command").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Art").mayOnlyBeAccessedByLayers("Api", "Config")
        .whereLayer("Room").mayOnlyBeAccessedByLayers("Api", "Command", "Config", "Art")
        .whereLayer("Link").mayOnlyBeAccessedByLayers("Config")
        .whereLayer("Upnp").mayOnlyBeAccessedByLayers("Link", "Config")
        .whereLayer("Relay").mayOnlyBeAccessedByLayers("Upnp", "Config", "Room", "Command")
        .whereLayer("Device").mayOnlyBeAccessedByLayers("Command", "Room", "Upnp", "Link", "Config", "Art")
        .because("config wires, api answers HTTP, command and room hold the behaviour, and only the wiring reaches "
            + "the speaker client, which they see through the device seam");

    @ArchTest
    static final ArchRule EVERY_CLASS_IS_IN_A_LAYER = classes()
        .should().resideInAnyPackage(BASE + ".config..", BASE + ".api..", BASE + ".command..",
            BASE + ".room..", BASE + ".art..", BASE + ".upnp", BASE + ".upnp.link..", BASE + ".device..",
            BASE + ".relay..")
        .because("a new package must be added to the layers above, with the direction its dependencies may take");

    @ArchTest
    static final ArchRule THE_RELAY_STANDS_ALONE = classes().that().resideInAPackage(BASE + ".relay..")
        .should().onlyDependOnClassesThat()
        .resideInAnyPackage(BASE + ".relay..", "org.gregochr.home.platform.core.time..", "org.slf4j..",
            "java..")
        .because("the relay engine knows nothing of rooms, UPnP, favourites or Spring");

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().assignedFrom(PackageSlices.of(BASE))
        .should().beFreeOfCycles();
}
