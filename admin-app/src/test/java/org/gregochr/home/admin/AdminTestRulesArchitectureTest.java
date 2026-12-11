package org.gregochr.home.admin;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.TestRules;

/** Rules for the tests themselves, which AGENTS.md asks reviewers to look for, shared by every module. */
@AnalyzeClasses(packages = "org.gregochr.home.admin", importOptions = ImportOption.OnlyIncludeTests.class)
class AdminTestRulesArchitectureTest {

    @ArchTest
    static final ArchRule THE_TEST_RULES_HOLD = TestRules.all();

    @ArchTest
    static final ArchRule PACT_TESTS_ARE_TAGGED = TestRules.pactTestsAreTagged();
}
