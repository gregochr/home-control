package org.gregochr.home.admin;

import java.util.Map;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.WallClockRules;

/**
 * Keeps elapsed time on the monotonic ticker in this module (H3): see {@link WallClockRules} for the bans. The admin
 * app has no wall-clock owner at all: it reads no clock, compares no {@code Instant} and takes no interval between
 * two readings. Every deadline is a duration handed to the exchange, which reads the ticker itself.
 */
@AnalyzeClasses(packages = "org.gregochr.home.admin", importOptions = ImportOption.DoNotIncludeTests.class)
class WallClockArchitectureTest {

    private static final Map<String, String> NO_OWNERS = Map.of();

    @ArchTest
    static final ArchRule NO_INTERVAL_BETWEEN_READINGS = WallClockRules.noIntervalBetweenReadings();

    @ArchTest
    static final ArchRule NO_INSTANT_ORDERING = WallClockRules.noInstantOrdering(NO_OWNERS);

    @ArchTest
    static final ArchRule NO_WALL_CLOCK_NOW = WallClockRules.noWallClockNow(NO_OWNERS);

    @ArchTest
    static final ArchRule NO_DIRECT_SYSTEM_TIME = WallClockRules.noDirectSystemTime();

    @ArchTest
    static final ArchRule CLOCK_ONLY_IN_THE_OWNERS = WallClockRules.clockOnlyInTheOwners(NO_OWNERS);
}
