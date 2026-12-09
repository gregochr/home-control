package org.gregochr.home.sonos;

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
@AnalyzeClasses(packages = "org.gregochr.home.sonos", importOptions = ImportOption.DoNotIncludeTests.class)
class WallClockArchitectureTest {

    private static final Map<String, String> WALL_CLOCK_OWNERS = Map.of(
        "org.gregochr.home.sonos.config.ClockBeans",
        "wires the platform wall Clock and ticker into the link as LinkClocks",
        "org.gregochr.home.sonos.upnp.link.LinkClocks",
        "carries the wall clock beside the ticker; the clock is only for the wall half of a lease",
        "org.gregochr.home.sonos.upnp.link.Lease",
        "a lease ends on either clock, as a suspended host outlasts the monotonic one (ADR-0025)",
        "org.gregochr.home.sonos.upnp.link.SubscriptionBook",
        "asks each lease whether it has ended on the wall clock as well as the ticker",
        "org.gregochr.home.sonos.upnp.link.SubscriptionManager",
        "takes the link clock to start leases and to ask the book about expiry");

    @ArchTest
    static final ArchRule NO_DURATION_BETWEEN = WallClockRules.noDurationBetween();

    @ArchTest
    static final ArchRule NO_INSTANT_ORDERING = WallClockRules.noInstantOrdering(WALL_CLOCK_OWNERS);

    @ArchTest
    static final ArchRule NO_DIRECT_SYSTEM_TIME = WallClockRules.noDirectSystemTime();

    @ArchTest
    static final ArchRule CLOCK_ONLY_IN_THE_OWNERS = WallClockRules.clockOnlyInTheOwners(WALL_CLOCK_OWNERS);
}
