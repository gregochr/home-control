package org.gregochr.home.deck;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

import java.util.Set;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.ResourceKey;

/**
 * Layering rules for deck-adapter (STEP-5, "Module layout"). Rules about packages that arrive in 5b (the Companion
 * pusher) are empty for now and bite as soon as the package does.
 */
@AnalyzeClasses(packages = "org.gregochr.home.deck", importOptions = ImportOption.DoNotIncludeTests.class)
class DeckArchitectureTest {

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.deck.api..", "org.gregochr.home.deck.config..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "org.springframework.boot..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.deck.api..", "org.gregochr.home.deck.config..")
        .should().dependOnClassesThat().resideInAPackage("org.gregochr.home.platform.web..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule EVENTS_KNOW_NEITHER_THE_DECK_NOR_COMPANION = noClasses()
        .that().resideInAPackage("org.gregochr.home.deck.events..")
        .should().dependOnClassesThat().resideInAnyPackage("org.gregochr.home.deck.deck..",
            "org.gregochr.home.deck.companion..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule COMPANION_KNOWS_NEITHER_THE_EVENTS_NOR_THE_DECK = noClasses()
        .that().resideInAPackage("org.gregochr.home.deck.companion..")
        .should().dependOnClassesThat().resideInAnyPackage("org.gregochr.home.deck.events..",
            "org.gregochr.home.deck.deck..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule THE_DECK_PACKAGE_DOES_NOT_KNOW_COMPANION = noClasses()
        .that().resideInAPackage("org.gregochr.home.deck.deck..")
        .should().dependOnClassesThat().resideInAPackage("org.gregochr.home.deck.companion..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule NO_DEVICE_SERVICE_IS_USED_AS_A_LIBRARY = noClasses()
        .should().dependOnClassesThat().resideInAnyPackage("org.gregochr.home.hue..", "org.gregochr.home.sonos..")
        .because("the adapter talks to the services over HTTP, never through their code")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule NO_DEVICE_SERVICE_PLUMBING_IS_USED = noClasses()
        .should().dependOnClassesThat().resideInAnyPackage("org.gregochr.home.platform.core.state..",
            "org.gregochr.home.platform.core.codec..", "org.gregochr.home.platform.core.command..")
        .because("the adapter is a client: it reads the wire shape itself and owns no device state or commands")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule EVENTS_USE_ONLY_THE_JDK_JACKSON_SLF4J_AND_FOUR_PARTS_OF_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.deck.events..")
        .should().onlyDependOnClassesThat(resideInAnyPackage("org.gregochr.home.deck.events..", "java..",
            "tools.jackson..", "org.slf4j..", "org.gregochr.home.platform.core.time..",
            "org.gregochr.home.platform.core.sse..", "org.gregochr.home.platform.core.liveness..",
            "org.gregochr.home.platform.core.text..").or(equivalentTo(ResourceKey.class)))
        .because("the stream client is a plain reader of the wire; the module table lists exactly these")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule COMPANION_USES_ONLY_THE_JDK_SLF4J_AND_TWO_PARTS_OF_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.deck.companion..")
        .should().onlyDependOnClassesThat(resideInAnyPackage("org.gregochr.home.deck.companion..", "java..",
            "org.slf4j..", "org.gregochr.home.platform.core.time..", "org.gregochr.home.platform.core.liveness.."))
        .because("the pusher is plain Java behind a port; the module table lists exactly these")
        .allowEmptyShould(true);

    /** The only classes of {@code events} the projection may read: the mirror, its views and three small types. */
    private static final Set<String> EVENTS_READ_BY_DECK = Set.of("View", "HueGroupView", "HueHomeView",
        "SonosRoomView", "SonosHomeView", "Mirror", "Mirror$Contents", "CommandOutcome", "LinkState", "ServiceName");

    private static final DescribedPredicate<JavaClass> READ_ONLY_PARTS_OF_EVENTS = new DescribedPredicate<>(
        "the mirror, its read-only views, CommandOutcome, LinkState and ServiceName") {
        @Override
        public boolean test(JavaClass type) {
            String prefix = "org.gregochr.home.deck.events.";
            return type.getName().startsWith(prefix)
                && EVENTS_READ_BY_DECK.contains(type.getName().substring(prefix.length()));
        }
    };

    @ArchTest
    static final ArchRule THE_DECK_PACKAGE_USES_ONLY_THE_JDK_SLF4J_THE_EVENT_VIEWS_AND_THREE_PARTS_OF_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.deck.deck..")
        .should().onlyDependOnClassesThat(resideInAnyPackage("org.gregochr.home.deck.deck..", "java..",
            "org.slf4j..", "org.gregochr.home.platform.core.text..", "org.gregochr.home.platform.core.time..")
            .or(READ_ONLY_PARTS_OF_EVENTS).or(equivalentTo(ResourceKey.class)))
        .because("the projection is pure Java over the mirror's read-only views; the module table lists these")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule THE_PACKAGES_HAVE_NO_CYCLES = slices().matching("org.gregochr.home.deck.(*)..")
        .should().beFreeOfCycles()
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule NO_STANDARD_STREAMS = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

    @ArchTest
    static final ArchRule NO_GENERIC_EXCEPTIONS = NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;

    @ArchTest
    static final ArchRule NO_JAVA_UTIL_LOGGING = NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

    @ArchTest
    static final ArchRule NO_FIELD_INJECTION = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
}
