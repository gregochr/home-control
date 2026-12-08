package org.gregochr.home.deck;

import static com.tngtech.archunit.base.DescribedPredicate.and;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.MockSettings;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoSettings;

/** Rules for the tests themselves, which AGENTS.md asks reviewers to look for. */
@AnalyzeClasses(packages = "org.gregochr.home.deck", importOptions = ImportOption.OnlyIncludeTests.class)
class DeckTestRulesArchitectureTest {

    @ArchTest
    static final ArchRule TESTS_DO_NOT_SLEEP = noClasses()
        .should().callMethodWhere(and(
            target(name("sleep")),
            target(owner(JavaClass.Predicates.equivalentTo(Thread.class)))))
        .because("tests wait on latches and manual time, never on the clock")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule TESTS_USE_NO_BROAD_MOCKITO_MATCHERS = noClasses()
        .should().callMethodWhere(and(
            target(nameMatching("any.*")),
            target(owner(JavaClass.Predicates.assignableTo(ArgumentMatchers.class)))))
        .because("tests use exact arguments and verifyNoMoreInteractions; Mockito.any() is ArgumentMatchers.any()")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule TESTS_DO_NOT_USE_LENIENT_MOCKS = noClasses()
        .should().callMethodWhere(and(
            target(name("lenient")),
            target(owner(JavaClass.Predicates.equivalentTo(Mockito.class)))))
        .because("a mock that is not used strictly hides a test that does not test")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule TESTS_DO_NOT_SET_LENIENT_STRICTNESS_ON_A_CLASS = noClasses()
        .should().beAnnotatedWith(makingMocksLenient(MockitoSettings.class))
        .because("@MockitoSettings(strictness = LENIENT) makes every mock of the class lenient")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule TESTS_DO_NOT_DECLARE_LENIENT_MOCKS = noFields()
        .should().beAnnotatedWith(makingMocksLenient(Mock.class))
        .because("@Mock(strictness = LENIENT) and @Mock(lenient = true) make that mock lenient")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule TESTS_DO_NOT_RELAX_STRICTNESS_WITH_SETTINGS = noClasses()
        .should().callMethodWhere(and(
            target(nameMatching("strictness")),
            target(owner(JavaClass.Predicates.assignableTo(MockSettings.class)))))
        .because("withSettings().strictness(...) is the lenient mock call by another name")
        .allowEmptyShould(true);

    /** An annotation of the type that sets the strictness to LENIENT, or {@code lenient} to true. */
    static DescribedPredicate<JavaAnnotation<?>> makingMocksLenient(Class<?> type) {
        return DescribedPredicate.describe("@" + type.getSimpleName() + " that makes mocks lenient",
            annotation -> annotation.getRawType().isEquivalentTo(type)
                && (annotation.get("strictness").map(value -> value.toString().contains("LENIENT")).orElse(false)
                    || annotation.get("lenient").map(Boolean.TRUE::equals).orElse(false)));
    }
}
