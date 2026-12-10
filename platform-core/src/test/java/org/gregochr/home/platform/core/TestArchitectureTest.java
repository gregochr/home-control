package org.gregochr.home.platform.core;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.TestRules;

/**
 * Rules for the tests themselves, shared by every module ({@link TestRules}). Time is controlled with
 * {@code ManualClock} and {@code ManualScheduler}, and real hand-offs between threads are awaited, so no test sleeps
 * or parks a thread itself (docs/PLAN.md section 8).
 */
@AnalyzeClasses(packages = "org.gregochr.home.platform.core", importOptions = ImportOption.OnlyIncludeTests.class)
class TestArchitectureTest {

    @ArchTest
    static final ArchRule THE_TEST_RULES_HOLD = TestRules.all();
}
