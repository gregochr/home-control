package org.gregochr.home.sonos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.SonosArchitectureTest.ONLY_API_AND_CONFIG_USE_THE_STATE_STORE;
import static org.gregochr.home.sonos.SonosArchitectureTest.ONLY_CONFIG_API_AND_COMMAND_USE_THE_COMMAND_QUEUES;
import static org.gregochr.home.sonos.SonosArchitectureTest.ONLY_THE_ROOM_STATES_AND_THE_WIRING_USE_DEVICE_REPORTS;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import org.gregochr.home.archfixture.QueuesHolder;
import org.gregochr.home.archfixture.ReportsHolder;
import org.gregochr.home.archfixture.StoreHolder;
import org.gregochr.home.sonos.room.RoomStates;
import org.junit.jupiter.api.Test;

/** Each publication rule of {@link SonosArchitectureTest} fails for a class that breaks it. */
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
        assertNames(evaluate(ONLY_THE_ROOM_STATES_AND_THE_WIRING_USE_DEVICE_REPORTS, ReportsHolder.class),
            ReportsHolder.class);
    }

    @Test
    void theAssemblerItselfMayDependOnDeviceReportsButItsNeighbourMayNot() {
        EvaluationResult result = evaluate(ONLY_THE_ROOM_STATES_AND_THE_WIRING_USE_DEVICE_REPORTS,
            RoomStates.class, ReportsHolder.class);

        assertNames(result, ReportsHolder.class);
        assertThat(String.join("\n", result.getFailureReport().getDetails())).doesNotContain("RoomStates.");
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
