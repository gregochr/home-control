package org.gregochr.home.platform.core;

import static com.tngtech.archunit.base.DescribedPredicate.and;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Rules for the tests themselves. Time is controlled with {@code ManualClock} and {@code ManualScheduler}, and
 * real hand-offs between threads are awaited with Awaitility, so no test sleeps (docs/PLAN.md section 8).
 */
@AnalyzeClasses(packages = "org.gregochr.home.platform.core", importOptions = ImportOption.OnlyIncludeTests.class)
class TestArchitectureTest {

    @ArchTest
    static final ArchRule TESTS_DO_NOT_SLEEP = noClasses()
        .should().callMethodWhere(and(
            target(name("sleep")),
            target(owner(JavaClass.Predicates.equivalentTo(Thread.class)))))
        .because("tests advance the ManualScheduler or await a condition instead of sleeping")
        .allowEmptyShould(true);
}
