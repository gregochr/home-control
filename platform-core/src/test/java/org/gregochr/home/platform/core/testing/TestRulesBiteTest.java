package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.archfixtures.testrules.MatcherFixtures;
import org.gregochr.home.archfixtures.testrules.PactFixtures;
import org.gregochr.home.archfixtures.testrules.WaitFixtures;
import org.junit.jupiter.api.Test;

/** The rules about waiting and matching in tests ({@link TestRules}) each fail for the code they ban. */
class TestRulesBiteTest {

    @Test
    void aReferenceToThreadSleepIsRefused() {
        RuleBites.assertRejects(TestRules.noSleep(), "references method <java.lang.Thread.sleep(long)>",
            WaitFixtures.SleepsByReference.class, WaitFixtures.Awaits.class);
    }

    @Test
    void aReferenceToTimeUnitSleepIsRefused() {
        RuleBites.assertRejects(TestRules.noSleep(), "references method <java.util.concurrent.TimeUnit.sleep(long)>",
            WaitFixtures.SleepsByUnitReference.class);
    }

    @Test
    void awaitingALatchIsNotSleeping() {
        RuleBites.assertAccepts(TestRules.noSleep(), WaitFixtures.Awaits.class);
    }

    @Test
    void parkingForATimeIsRefused() {
        RuleBites.assertRejects(TestRules.noParking(),
            "calls method <java.util.concurrent.locks.LockSupport.parkNanos(long)>",
            WaitFixtures.ParksForNanos.class, WaitFixtures.Awaits.class);
    }

    @Test
    void parkingUntilATimeIsRefused() {
        RuleBites.assertRejects(TestRules.noParking(),
            "calls method <java.util.concurrent.locks.LockSupport.parkUntil(long)>", WaitFixtures.ParksUntil.class);
    }

    @Test
    void aReferenceToParkIsRefused() {
        RuleBites.assertRejects(
            TestRules.noParking(), "references method <java.util.concurrent.locks.LockSupport.park()>",
            WaitFixtures.ParksByReference.class);
    }

    @Test
    void theCoreTestingFixturesMayPark() {
        RuleBites.assertAccepts(TestRules.noParking(), Stubborn.class, Pause.class, WaitFixtures.Awaits.class);
    }

    @Test
    void anyOnMockitoIsRefusedAsWellAsAnyOnArgumentMatchers() {
        RuleBites.assertRejects(TestRules.noBroadMatchers(), "calls method <org.mockito.Mockito.any(java.lang.Class)>",
            MatcherFixtures.AnyFromMockito.class, MatcherFixtures.ExactMatcher.class);
        RuleBites.assertRejects(TestRules.noBroadMatchers(), "calls method <org.mockito.ArgumentMatchers.anyString()>",
            MatcherFixtures.AnyFromArgumentMatchers.class, MatcherFixtures.ExactMatcher.class);
    }

    @Test
    void aReferenceToAnyMatcherIsRefused() {
        RuleBites.assertRejects(
            TestRules.noBroadMatchers(), "references method <org.mockito.ArgumentMatchers.anyInt()>",
            MatcherFixtures.AnyByReference.class);
    }

    @Test
    void anExactMatcherIsAllowed() {
        RuleBites.assertAccepts(TestRules.noBroadMatchers(), MatcherFixtures.ExactMatcher.class);
    }

    @Test
    void theCombinedRuleRefusesEachBannedThing() {
        RuleBites.assertRejects(TestRules.all(), "references method <java.lang.Thread.sleep(long)>",
            WaitFixtures.SleepsByReference.class, WaitFixtures.Awaits.class);
        RuleBites.assertRejects(
            TestRules.all(), "calls method <java.util.concurrent.locks.LockSupport.parkNanos(long)>",
            WaitFixtures.ParksForNanos.class,
            WaitFixtures.Awaits.class);
        RuleBites.assertRejects(
            TestRules.all(), "calls method <org.mockito.Mockito.any(java.lang.Class)>",
            MatcherFixtures.AnyFromMockito.class,
            WaitFixtures.Awaits.class);
    }

    @Test
    void theCombinedRulePassesForCleanTests() {
        RuleBites.assertAccepts(TestRules.all(), WaitFixtures.Awaits.class, MatcherFixtures.ExactMatcher.class);
    }

    private static final List<String> PACT_MARKERS = List.of(PactFixtures.ON_CLASS, PactFixtures.ON_METHOD);

    @Test
    void aClassMarkedForPactAndNotTaggedIsRefused() {
        RuleBites.assertRejects(TestRules.pactTestsAreTagged(PACT_MARKERS), "is not tagged @Tag(\"pact\")",
            PactFixtures.ClassUntagged.class, PactFixtures.ClassTagged.class, PactFixtures.Unmarked.class);
    }

    @Test
    void aClassWithAMarkedMethodAndNoTagIsRefused() {
        RuleBites.assertRejects(TestRules.pactTestsAreTagged(PACT_MARKERS), "is not tagged @Tag(\"pact\")",
            PactFixtures.MethodUntagged.class, PactFixtures.MethodTagged.class);
    }

    @Test
    void anotherTagIsNotThePactTag() {
        RuleBites.assertRejects(TestRules.pactTestsAreTagged(PACT_MARKERS), "is not tagged @Tag(\"pact\")",
            PactFixtures.WrongTag.class, PactFixtures.ClassTagged.class);
    }

    @Test
    void taggedPactClassesAndUnmarkedClassesPass() {
        RuleBites.assertAccepts(TestRules.pactTestsAreTagged(PACT_MARKERS), PactFixtures.ClassTagged.class,
            PactFixtures.MethodTagged.class, PactFixtures.Unmarked.class);
    }

    @Test
    void theTagMayComeFromAContainerAMetaAnnotationOrASuperclass() {
        RuleBites.assertAccepts(TestRules.pactTestsAreTagged(PACT_MARKERS), PactFixtures.TagsContainer.class,
            PactFixtures.MetaTagged.class, PactFixtures.Inherits.class, PactFixtures.ClassTagged.class);
    }

    @Test
    void aContainerWithoutThePactTagIsRefused() {
        RuleBites.assertRejects(TestRules.pactTestsAreTagged(PACT_MARKERS), "is not tagged @Tag(\"pact\")",
            PactFixtures.TagsWithoutPact.class, PactFixtures.ClassTagged.class);
    }

    @Test
    void thePactRuleNamesPactsOwnAnnotations() {
        assertThat(TestRules.pactTestsAreTagged().getDescription())
            .startsWith("every test class that uses Pact should be tagged pact")
            .contains("PIT excludes the pact group");
    }
}
