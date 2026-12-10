package org.gregochr.home.platform.core.testing;

import org.gregochr.home.archfixtures.testrules.MatcherFixtures;
import org.gregochr.home.archfixtures.testrules.WaitFixtures;
import org.junit.jupiter.api.Test;

/** The rules about waiting and matching in tests ({@link TestRules}) each fail for the code they ban. */
class TestRulesBiteTest {

    @Test
    void aReferenceToThreadSleepIsRefused() {
        RuleBites.rejects(TestRules.noSleep(), "references method <java.lang.Thread.sleep(long)>",
            WaitFixtures.SleepsByReference.class, WaitFixtures.Awaits.class);
    }

    @Test
    void aCallOfTimeUnitSleepIsRefused() {
        RuleBites.rejects(TestRules.noSleep(), "calls method <java.util.concurrent.TimeUnit.sleep(long)>",
            WaitFixtures.SleepsByUnit.class, WaitFixtures.Awaits.class);
    }

    @Test
    void aReferenceToTimeUnitSleepIsRefused() {
        RuleBites.rejects(TestRules.noSleep(), "references method <java.util.concurrent.TimeUnit.sleep(long)>",
            WaitFixtures.SleepsByUnitReference.class);
    }

    @Test
    void awaitingALatchIsNotSleeping() {
        RuleBites.accepts(TestRules.noSleep(), WaitFixtures.Awaits.class);
    }

    @Test
    void parkingForATimeIsRefused() {
        RuleBites.rejects(TestRules.noParking(),
            "calls method <java.util.concurrent.locks.LockSupport.parkNanos(long)>",
            WaitFixtures.ParksForNanos.class, WaitFixtures.Awaits.class);
    }

    @Test
    void parkingUntilATimeIsRefused() {
        RuleBites.rejects(TestRules.noParking(),
            "calls method <java.util.concurrent.locks.LockSupport.parkUntil(long)>", WaitFixtures.ParksUntil.class);
    }

    @Test
    void aReferenceToParkIsRefused() {
        RuleBites.rejects(TestRules.noParking(), "references method <java.util.concurrent.locks.LockSupport.park()>",
            WaitFixtures.ParksByReference.class);
    }

    @Test
    void theCoreTestingFixturesMayPark() {
        RuleBites.accepts(TestRules.noParking(), Stubborn.class, Pause.class, WaitFixtures.Awaits.class);
    }

    @Test
    void anyOnMockitoIsRefusedAsWellAsAnyOnArgumentMatchers() {
        RuleBites.rejects(TestRules.noBroadMatchers(), "calls method <org.mockito.Mockito.any(java.lang.Class)>",
            MatcherFixtures.AnyFromMockito.class, MatcherFixtures.ExactMatcher.class);
        RuleBites.rejects(TestRules.noBroadMatchers(), "calls method <org.mockito.ArgumentMatchers.anyString()>",
            MatcherFixtures.AnyFromArgumentMatchers.class, MatcherFixtures.ExactMatcher.class);
    }

    @Test
    void aReferenceToAnyMatcherIsRefused() {
        RuleBites.rejects(TestRules.noBroadMatchers(), "references method <org.mockito.ArgumentMatchers.anyInt()>",
            MatcherFixtures.AnyByReference.class);
    }

    @Test
    void anExactMatcherIsAllowed() {
        RuleBites.accepts(TestRules.noBroadMatchers(), MatcherFixtures.ExactMatcher.class);
    }

    @Test
    void theCombinedRuleRefusesEachBannedThing() {
        RuleBites.rejects(TestRules.all(), "references method <java.lang.Thread.sleep(long)>",
            WaitFixtures.SleepsByReference.class, WaitFixtures.Awaits.class);
        RuleBites.rejects(TestRules.all(), "LockSupport.parkNanos", WaitFixtures.ParksForNanos.class,
            WaitFixtures.Awaits.class);
        RuleBites.rejects(TestRules.all(), "Mockito.any", MatcherFixtures.AnyFromMockito.class,
            WaitFixtures.Awaits.class);
    }

    @Test
    void theCombinedRulePassesForCleanTests() {
        RuleBites.accepts(TestRules.all(), WaitFixtures.Awaits.class, MatcherFixtures.ExactMatcher.class);
    }
}
