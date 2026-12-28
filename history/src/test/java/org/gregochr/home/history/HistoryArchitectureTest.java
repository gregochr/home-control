package org.gregochr.home.history;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.ClientRules;
import org.gregochr.home.platform.core.testing.ServiceRules;

/** The rules of the history: a client of the services, with the database in one package. */
@AnalyzeClasses(packages = "org.gregochr.home.history", importOptions = ImportOption.DoNotIncludeTests.class)
class HistoryArchitectureTest {

    private static final String BASE = "org.gregochr.home.history";

    @ArchTest
    static final ArchRule THE_HISTORY_IS_A_CLIENT = ClientRules.onlyThePlatformsPublicParts(BASE);

    @ArchTest
    static final ArchRule ONLY_THE_STORE_USES_JDBC = classes()
        .that(DescribedPredicate.describe("use java.sql", (JavaClass type) -> type.getDirectDependenciesFromSelf()
            .stream().anyMatch(use -> use.getTargetClass().getPackageName().startsWith("java.sql"))))
        .should().resideInAPackage(BASE + ".store..")
        .because("SQL lives in one package (docs/STEP-13.md section 4)");

    @ArchTest
    static final ArchRule NO_DRIVER_CLASS_IS_NAMED = noClasses()
        .should().dependOnClassesThat().resideInAPackage("org.sqlite..")
        .because("the driver is a runtime dependency");

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();
}
