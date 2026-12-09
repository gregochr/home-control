package org.gregochr.home.platform.web;

import java.util.Map;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.WallClockRules;

/**
 * Keeps elapsed time on the monotonic ticker in this module (H3): see {@link WallClockRules} for the bans and the
 * meaning of an owner. Each owner below is a class where the wall clock is the point, with the reason.
 */
@AnalyzeClasses(packages = "org.gregochr.home.platform.web", importOptions = ImportOption.DoNotIncludeTests.class)
class WallClockArchitectureTest {

    private static final Map<String, String> WALL_CLOCK_OWNERS = Map.of(
        "org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration$TimeConfiguration",
        "builds the one wall Clock bean the services' timestamps read",
        "org.gregochr.home.platform.web.HomePlatformServiceAutoConfiguration$QueueConfiguration",
        "hands the wall Clock to the state store and the queue dependencies, for event and command timestamps",
        "org.gregochr.home.platform.web.HomePlatformServiceAutoConfiguration$Seams",
        "carries the wall Clock with the ticker and scheduler into the queue wiring");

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
