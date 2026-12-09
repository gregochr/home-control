package org.gregochr.home.hue;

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
@AnalyzeClasses(packages = "org.gregochr.home.hue", importOptions = ImportOption.DoNotIncludeTests.class)
class WallClockArchitectureTest {

    private static final Map<String, String> WALL_CLOCK_OWNERS = Map.of(
        "org.gregochr.home.hue.bridge.BridgeTime",
        "carries the wall clock for certificate validity beside the ticker the client uses",
        "org.gregochr.home.hue.bridge.BridgeTrust",
        "checks the bridge certificate against the dates on the wall clock",
        "org.gregochr.home.hue.bridge.ChainPolicy",
        "certificate validity is a calendar date, so it is judged on the wall clock",
        "org.gregochr.home.hue.bridge.BridgeClient",
        "passes the certificate clock from BridgeTime to BridgeTrust and uses it for nothing else",
        "org.gregochr.home.hue.config.BridgeBeans",
        "wires the platform wall Clock into the bridge trust",
        "org.gregochr.home.hue.command.SnapshotRunner",
        "stamps a room snapshot with the wall-clock time it was taken, for display");

    @ArchTest
    static final ArchRule NO_DURATION_BETWEEN = WallClockRules.noDurationBetween();

    @ArchTest
    static final ArchRule NO_INSTANT_ORDERING = WallClockRules.noInstantOrdering(WALL_CLOCK_OWNERS);

    @ArchTest
    static final ArchRule NO_DIRECT_SYSTEM_TIME = WallClockRules.noDirectSystemTime();

    @ArchTest
    static final ArchRule CLOCK_ONLY_IN_THE_OWNERS = WallClockRules.clockOnlyInTheOwners(WALL_CLOCK_OWNERS);
}
