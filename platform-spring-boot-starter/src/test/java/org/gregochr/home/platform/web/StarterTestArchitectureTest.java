package org.gregochr.home.platform.web;

import static com.tngtech.archunit.base.DescribedPredicate.and;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.SimpleConditionEvent.violated;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;

/**
 * Rules for the starter's tests. Time is controlled with the manual clock and scheduler and hand-offs between
 * threads are awaited, so no test sleeps; and every test that starts a Spring context is tagged {@code spring}, so
 * the mutation run (which does not need a web server) can leave them out.
 */
@Tag("spring")
@AnalyzeClasses(packages = "org.gregochr.home.platform.web", importOptions = ImportOption.OnlyIncludeTests.class)
class StarterTestArchitectureTest {

    private static final ArchCondition<JavaClass> TAGGED_SPRING = new ArchCondition<>("be tagged @Tag(\"spring\")") {
        @Override
        public void check(JavaClass item, ConditionEvents events) {
            boolean tagged = item.tryGetAnnotationOfType(Tag.class)
                .map(annotation -> "spring".equals(annotation.value())).orElse(false);
            if (!tagged) {
                events.add(violated(item, item.getName() + " starts a Spring context but is not tagged spring"));
            }
        }
    };

    @ArchTest
    static final ArchRule TESTS_DO_NOT_SLEEP = noClasses()
        .should().callMethodWhere(and(
            target(name("sleep")),
            target(owner(JavaClass.Predicates.equivalentTo(Thread.class)))))
        .because("tests advance the ManualScheduler or await a condition instead of sleeping")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule SPRING_TESTS_ARE_TAGGED = classes()
        .that().areAnnotatedWith(SpringBootTest.class)
        .or().areAnnotatedWith(WebMvcTest.class)
        .or().areAnnotatedWith(AutoConfigureMockMvc.class)
        .or().areAnnotatedWith(ContextConfiguration.class)
        .should(TAGGED_SPRING)
        .allowEmptyShould(true);
}
