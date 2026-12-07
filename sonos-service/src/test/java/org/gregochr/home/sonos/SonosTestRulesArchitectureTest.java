package org.gregochr.home.sonos;

import static com.tngtech.archunit.base.DescribedPredicate.and;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

/** Rules for the tests themselves, which AGENTS.md asks reviewers to look for. */
@AnalyzeClasses(packages = "org.gregochr.home.sonos", importOptions = ImportOption.OnlyIncludeTests.class)
class SonosTestRulesArchitectureTest {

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
}
