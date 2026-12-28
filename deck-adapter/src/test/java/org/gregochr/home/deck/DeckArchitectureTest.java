package org.gregochr.home.deck;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import java.util.Set;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.deck.follow.LinkState;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.http.BaseUrl;
import org.gregochr.home.platform.core.media.MusicItem;
import tools.jackson.databind.json.JsonMapper;
import org.gregochr.home.platform.core.testing.ServiceRules;

/**
 * What each deck-adapter package may import (STEP-5, "Module layout"). The direction between packages is in
 * {@code DeckLayersArchitectureTest}.
 */
@AnalyzeClasses(packages = "org.gregochr.home.deck", importOptions = ImportOption.DoNotIncludeTests.class)
class DeckArchitectureTest {

    private static final String BASE = "org.gregochr.home.deck";

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = ServiceRules.springOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE =
        ServiceRules.starterWebOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule THE_FOLLOWER_USES_ONLY_THE_JDK_JACKSON_SLF4J_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.deck.follow..")
        .should().onlyDependOnClassesThat(resideInAnyPackage("org.gregochr.home.deck.follow..", "java..",
            "tools.jackson..", "org.slf4j..", "org.gregochr.home.platform.core.."))
        .because("the follower is to become a library of its own, so it names nothing of the deck (STEP-13, 3)");

    @ArchTest
    static final ArchRule EVENTS_USE_ONLY_THE_FOLLOWER_THE_JDK_JACKSON_SLF4J_AND_FOUR_PARTS_OF_PLATFORM_CORE =
        classes()
            .that().resideInAPackage("org.gregochr.home.deck.events..")
            .should().onlyDependOnClassesThat(resideInAnyPackage("org.gregochr.home.deck.events..",
                "org.gregochr.home.deck.follow..", "java..", "tools.jackson..", "org.slf4j..",
                "org.gregochr.home.platform.core.text..", "org.gregochr.home.platform.core.json..",
                "org.gregochr.home.platform.core.media..")
                .or(equivalentTo(ResourceKey.class)))
            .because("the deck's half reads the wire and fills the mirror; the module table lists exactly these");

    @ArchTest
    static final ArchRule COMPANION_USES_ONLY_THE_JDK_SLF4J_AND_TWO_PARTS_OF_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.deck.companion..")
        .should().onlyDependOnClassesThat(resideInAnyPackage("org.gregochr.home.deck.companion..", "java..",
            "org.slf4j..", "org.gregochr.home.platform.core.time..", "org.gregochr.home.platform.core.liveness.."))
        .because("the pusher is plain Java behind a port; the module table lists exactly these");

    /** The only classes of {@code events} the projection may read: the mirror, its views and two small types. */
    private static final Set<String> EVENTS_READ_BY_DECK = Set.of("View", "HueGroupView", "HueHomeView",
        "SonosRoomView", "SonosHomeView",
        "MusicEntryView", "MusicHomeView", "Mirror", "Mirror$Contents", "CommandOutcome", "ServiceName");

    private static final DescribedPredicate<JavaClass> READ_ONLY_PARTS_OF_EVENTS = new DescribedPredicate<>(
        "the mirror, its read-only views, CommandOutcome and ServiceName") {
        @Override
        public boolean test(JavaClass type) {
            String prefix = "org.gregochr.home.deck.events.";
            return type.getName().startsWith(prefix)
                && EVENTS_READ_BY_DECK.contains(type.getName().substring(prefix.length()));
        }
    };

    @ArchTest
    static final ArchRule THE_DECK_PACKAGE_USES_ONLY_THE_JDK_SLF4J_THE_EVENT_VIEWS_AND_FIVE_PARTS_OF_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.deck.deck..")
        .should().onlyDependOnClassesThat(resideInAnyPackage("org.gregochr.home.deck.deck..", "java..",
            "org.slf4j..", "org.gregochr.home.platform.core.text..", "org.gregochr.home.platform.core.time..")
            .or(READ_ONLY_PARTS_OF_EVENTS).or(equivalentTo(LinkState.class)).or(equivalentTo(ResourceKey.class))
            .or(equivalentTo(BaseUrl.class)).or(equivalentTo(MusicItem.class))
            .or(equivalentTo(MusicItem.Provider.class)).or(equivalentTo(MusicItem.Type.class))
            .or(equivalentTo(JsonMapper.class)))
        .because("the projection is pure Java over the mirror's read-only views; the module table lists these");

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();
}
