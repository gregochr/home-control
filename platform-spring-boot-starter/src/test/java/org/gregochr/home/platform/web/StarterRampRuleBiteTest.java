package org.gregochr.home.platform.web;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.gregochr.home.platform.web.rampfixture.StrayRunnerBuilder;
import org.junit.jupiter.api.Test;

/** The starter's rule that only its auto-configuration builds the ramp runner fails for a class that builds one. */
class StarterRampRuleBiteTest {

    @Test
    void aClassOtherThanTheAutoConfigurationThatBuildsARunnerBreaksTheRule() {
        var imported = new ClassFileImporter().importClasses(StrayRunnerBuilder.class);

        assertThatThrownBy(() -> StarterArchitectureTest.onlyTheAutoConfigurationBuilds().check(imported))
            .isInstanceOf(AssertionError.class).hasMessageContaining(StrayRunnerBuilder.class.getName());
    }
}
