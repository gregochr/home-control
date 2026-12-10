package org.gregochr.home.hue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.HueArchitectureTest.ONLY_API_AND_CONFIG_USE_THE_STATE_STORE;
import static org.gregochr.home.hue.HueArchitectureTest.ONLY_CONFIG_API_AND_COMMAND_USE_THE_COMMAND_QUEUES;
import static org.gregochr.home.hue.HueArchitectureTest.ONLY_THE_CATALOGUE_SERVICE_AND_THE_WIRING_USE_DEVICE_REPORTS;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import org.gregochr.home.archfixture.QueuesHolder;
import org.gregochr.home.archfixture.ReportsHolder;
import org.gregochr.home.archfixture.StoreHolder;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.junit.jupiter.api.Test;

/** Each publication rule of {@link HueArchitectureTest} fails for a class that breaks it. */
class PublicationRulesBiteTest {

    private static EvaluationResult evaluate(ArchRule rule, Class<?>... classes) {
        JavaClasses imported = new ClassFileImporter().importClasses(classes);
        return rule.evaluate(imported);
    }

    private static void assertNames(EvaluationResult result, Class<?> offender) {
        assertThat(result.hasViolation()).isTrue();
        assertThat(String.join("\n", result.getFailureReport().getDetails())).contains(offender.getSimpleName());
    }

    @Test
    void aClassOutsideTheAssemblerAndTheWiringMayNotDependOnDeviceReports() {
        assertNames(evaluate(ONLY_THE_CATALOGUE_SERVICE_AND_THE_WIRING_USE_DEVICE_REPORTS, ReportsHolder.class),
            ReportsHolder.class);
    }

    @Test
    void theAssemblerItselfMayDependOnDeviceReportsButItsNeighbourMayNot() {
        EvaluationResult result = evaluate(ONLY_THE_CATALOGUE_SERVICE_AND_THE_WIRING_USE_DEVICE_REPORTS,
            CatalogueService.class, ReportsHolder.class);

        assertNames(result, ReportsHolder.class);
        assertThat(String.join("\n", result.getFailureReport().getDetails())).doesNotContain("CatalogueService.");
    }

    @Test
    void aClassOutsideConfigApiAndCommandMayNotDependOnTheCommandQueues() {
        assertNames(evaluate(ONLY_CONFIG_API_AND_COMMAND_USE_THE_COMMAND_QUEUES, QueuesHolder.class),
            QueuesHolder.class);
    }

    @Test
    void aClassOutsideApiAndConfigMayNotDependOnTheStateStore() {
        assertNames(evaluate(ONLY_API_AND_CONFIG_USE_THE_STATE_STORE, StoreHolder.class),
            StoreHolder.class);
    }
}
