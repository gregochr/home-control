package org.gregochr.home.history;

import java.util.Map;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.WallClockRules;

/** Keeps elapsed time on the monotonic ticker (see {@link WallClockRules}). */
@AnalyzeClasses(packages = "org.gregochr.home.history", importOptions = ImportOption.DoNotIncludeTests.class)
class WallClockArchitectureTest {

    private static final Map<String, String> WALL_CLOCK_OWNERS = Map.of(
        "org.gregochr.home.history.store.StoreSettings", "is given the clock",
        "org.gregochr.home.history.store.HistoryStore", "dates what is received and heard");

    @ArchTest
    static final ArchRule NO_INTERVAL_BETWEEN_READINGS = WallClockRules.noIntervalBetweenReadings();

    @ArchTest
    static final ArchRule NO_INSTANT_ORDERING = WallClockRules.noInstantOrdering(WALL_CLOCK_OWNERS);

    @ArchTest
    static final ArchRule NO_WALL_CLOCK_NOW = WallClockRules.noWallClockNow(WALL_CLOCK_OWNERS);

    @ArchTest
    static final ArchRule NO_DIRECT_SYSTEM_TIME = WallClockRules.noDirectSystemTime();

    @ArchTest
    static final ArchRule CLOCK_ONLY_IN_THE_OWNERS = WallClockRules.clockOnlyInTheOwners(WALL_CLOCK_OWNERS);
}
