package org.gregochr.home.music;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.TestRules;

/** Rules for the tests themselves, shared by every module. */
@AnalyzeClasses(packages = "org.gregochr.home.music", importOptions = ImportOption.OnlyIncludeTests.class)
class MusicTestRulesArchitectureTest {

    @ArchTest
    static final ArchRule THE_TEST_RULES_HOLD = TestRules.all();
}
