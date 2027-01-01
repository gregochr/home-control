package org.gregochr.home.music;

import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.util.Set;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.music.library.EntryState;
import org.gregochr.home.music.library.LibraryService;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.testing.ServiceRules;

/**
 * The rules of music-service: it takes no commands, plays nothing and calls nobody. Only {@code api} and
 * {@code config} may use Spring, and the direction between packages is in {@code MusicLayersArchitectureTest}.
 */
@AnalyzeClasses(packages = "org.gregochr.home.music", importOptions = ImportOption.DoNotIncludeTests.class)
class MusicArchitectureTest {

    private static final String BASE = "org.gregochr.home.music";

    @ArchTest
    static final ArchRule ONLY_CONFIG_USES_THE_COMMAND_QUEUES = ServiceRules.onlyTheseDependOn(CommandQueues.class,
        BASE, Set.of(), Set.of("config"), "the service takes no commands");

    @ArchTest
    static final ArchRule ONLY_APPLE_CALLS_OUT = noClasses().that().resideOutsideOfPackage(BASE + ".apple..")
        .should().dependOnClassesThat().resideInAPackage("java.net.http..")
        .because("the apple package is the only one that calls anyone, and only Apple (docs/STEP-12B.md)");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = ServiceRules.springOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule ONLY_THE_LIBRARY_SERVICE_AND_THE_WIRING_USE_DEVICE_REPORTS =
        ServiceRules.deviceReportsOnlyIn(BASE, LibraryService.class);

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_THE_STATE_STORE = ServiceRules.stateStoreOnlyIn(BASE);

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE =
        ServiceRules.starterWebOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule NO_SERVICE_DEPENDS_ON_ANOTHER = ServiceRules.noSiblingServices(BASE);

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();

    /** Only {@code of(Said)} makes a reported state, so no code can say what is unknown beside the members. */
    @ArchTest
    static final ArchRule ONLY_A_STATE_ITSELF_CALLS_ITS_CONSTRUCTOR = noClasses()
        .that().doNotBelongToAnyOf(EntryState.class)
        .should().callConstructorWhere(target(owner(equivalentTo(EntryState.class))));
}
