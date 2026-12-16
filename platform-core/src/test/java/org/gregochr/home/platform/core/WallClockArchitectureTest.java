package org.gregochr.home.platform.core;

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
@AnalyzeClasses(packages = "org.gregochr.home.platform.core", importOptions = ImportOption.DoNotIncludeTests.class)
class WallClockArchitectureTest {

    private static final String P = "org.gregochr.home.platform.core.";
    private static final Map<String, String> WALL_CLOCK_OWNERS = Map.ofEntries(
        Map.entry(P + "time.Ticker",
            "forClock and following turn a Clock into the ticker that goes with it; the one reader of System.nanoTime"),
        Map.entry(P + "state.StateStore",
            "stamps each event with the wall-clock time it was recorded, and picks the ticker for the clock"),
        Map.entry(P + "state.EventLog",
            "stamps each event and each snapshot with the wall-clock time, for people to read"),
        Map.entry(P + "command.QueueDependencies",
            "carries the wall clock beside the ticker into the queues, for timestamps"),
        Map.entry(P + "command.CommandQueues",
            "stamps a command with the wall-clock time it was accepted"),
        Map.entry(P + "command.ResourceQueue",
            "stamps a command with the wall-clock time it started"),
        Map.entry(P + "command.RunningCommand",
            "hands the wall clock to the executor in its ExecutionContext, for timestamps"),
        Map.entry(P + "command.Settler",
            "stamps a command with the wall-clock time it finished"),
        Map.entry(P + "command.RampClock",
            "turns a ramp's start instant into a tick once, from the clock the context carries; never for timing"),
        Map.entry(P + "command.RampWindow",
            "judges a client's ramp start instant against the allowed window at intake; no wait is measured on it"),
        Map.entry(P + "command.ExecutionContext",
            "carries the wall clock to executors for timestamps such as a snapshot; never for timing"));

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
