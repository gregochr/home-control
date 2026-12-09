package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.platform.core.testing.wallclockfixture.Violators;
import org.junit.jupiter.api.Test;

/** Proves each wall-clock rule fails on the code it bans, in both forms, and passes on clean code. */
class WallClockRulesTest {

    private static final String V = Violators.class.getName() + "$";
    private static final Map<String, String> NO_OWNERS = Map.of();

    private static JavaClasses of(Class<?>... classes) {
        return new ClassFileImporter().importClasses(classes);
    }

    private static void failsWith(ArchRule rule, JavaClasses classes, String... fragments) {
        var assertion = assertThatThrownBy(() -> rule.check(classes)).isInstanceOf(AssertionError.class);
        for (String fragment : fragments) {
            assertion.hasMessageContaining(fragment);
        }
    }

    @Test
    void durationBetweenIsCaughtAsACallAndAsAReference() {
        failsWith(WallClockRules.noIntervalBetweenReadings(), of(Violators.DurationBetween.class),
            "calls method <java.time.Duration.between(", "references method <java.time.Duration.between(");
    }

    @Test
    void aUnitsBetweenIsCaughtAsACallAndAsAReference() {
        failsWith(WallClockRules.noIntervalBetweenReadings(), of(Violators.UnitBetween.class),
            "calls method <java.time.temporal.ChronoUnit.between(",
            "references method <java.time.temporal.ChronoUnit.between(");
    }

    @Test
    void untilIsCaughtAsACallAndAsAReference() {
        failsWith(WallClockRules.noIntervalBetweenReadings(), of(Violators.InstantUntil.class),
            "calls method <java.time.Instant.until(", "references method <java.time.Instant.until(");
    }

    @Test
    void orderingInstantsIsCaughtForEachMethodAsACallAndAsAReference() {
        failsWith(WallClockRules.noInstantOrdering(NO_OWNERS), of(Violators.InstantOrdering.class),
            "calls method <java.time.Instant.isBefore(", "calls method <java.time.Instant.isAfter(",
            "calls method <java.time.Instant.compareTo(", "references method <java.time.Instant.isBefore(",
            "references method <java.time.Instant.isAfter(", "references method <java.time.Instant.compareTo(");
    }

    @Test
    void nowIsCaughtOnInstantAndOnOtherJavaTimeClassesAsACallAndAsAReference() {
        failsWith(WallClockRules.noWallClockNow(NO_OWNERS), of(Violators.Now.class),
            "calls method <java.time.Instant.now(", "calls method <java.time.LocalDateTime.now(",
            "references method <java.time.Instant.now(", "references method <java.time.LocalDateTime.now(");
    }

    @Test
    void theSystemTimeSourcesAreCaughtAsACallAndAsAReference() {
        failsWith(WallClockRules.noDirectSystemTime(), of(Violators.SystemTime.class),
            "calls method <java.lang.System.nanoTime(", "calls method <java.lang.System.currentTimeMillis(",
            "references method <java.lang.System.nanoTime(", "references method <java.lang.System.currentTimeMillis(");
    }

    @Test
    void aClockFieldIsCaught() {
        failsWith(WallClockRules.clockOnlyInTheOwners(NO_OWNERS), of(Violators.UsesClock.class),
            "has type <java.time.Clock>");
    }

    @Test
    void anInstantSourceIsCaughtToo() {
        failsWith(WallClockRules.clockOnlyInTheOwners(NO_OWNERS), of(Violators.UsesInstantSource.class),
            "java.time.InstantSource");
    }

    @Test
    void aClockHandedOverByAMethodCallIsCaughtWithoutTheTypeBeingNamed() {
        Map<String, String> owners = Map.of(V + "ClockHolder", "hands the clock out");

        failsWith(WallClockRules.clockOnlyInTheOwners(owners), of(Violators.ClockHandOff.class,
            Violators.ClockHolder.class), "ClockHandOff.epoch(", "ClockHolder.clock()");
    }

    @Test
    void anOwnerMayUseAClockAndOrderAndReadNow() {
        Map<String, String> owners = Map.of(V + "UsesClock", "reads the clock for a timestamp",
            V + "InstantOrdering", "orders timestamps", V + "Now", "reads now");

        assertThatCode(() -> WallClockRules.clockOnlyInTheOwners(Map.of(V + "UsesClock", "reads the clock"))
            .check(of(Violators.UsesClock.class, Violators.Clean.class))).doesNotThrowAnyException();
        assertThatCode(() -> WallClockRules.noInstantOrdering(owners).check(of(Violators.InstantOrdering.class,
            Violators.Clean.class)))
            .doesNotThrowAnyException();
        assertThatCode(() -> WallClockRules.noWallClockNow(owners)
            .check(of(Violators.Now.class, Violators.Clean.class)))
            .doesNotThrowAnyException();
    }

    @Test
    void aNestedClassListedWithItsDollarNameIsAcceptedAndItsOuterClassNeedsNoEntry() {
        Map<String, String> owners = Map.of(V + "NestedOwner$Inner", "the nested class reads the clock");

        assertThatCode(() -> WallClockRules.clockOnlyInTheOwners(owners)
            .check(of(Violators.NestedOwner.class, Violators.NestedOwner.Inner.class, Violators.Clean.class)))
            .doesNotThrowAnyException();
    }

    @Test
    void anOwnerThatListsItsOuterClassAcceptsItsNestedClasses() {
        Map<String, String> owners = Map.of(V + "NestedOwner", "the class and its nested ones");

        assertThatCode(() -> WallClockRules.noWallClockNow(owners)
            .check(of(Violators.NestedOwner.class, Violators.NestedOwner.Inner.class, Violators.Clean.class)))
            .doesNotThrowAnyException();
        failsWith(WallClockRules.clockOnlyInTheOwners(owners),
            of(Violators.NestedOwner.class, Violators.NestedOwner.Inner.class, Violators.Clean.class),
            "should use a Clock");
    }

    @Test
    void anOwnerThatDoesNotExistFails() {
        Map<String, String> owners = Map.of(V + "Gone", "was renamed");

        failsWith(WallClockRules.clockOnlyInTheOwners(owners), of(Violators.Clean.class), "Gone");
    }

    @Test
    void anOwnerThatNoLongerUsesAClockFails() {
        Map<String, String> owners = Map.of(V + "NoClock", "used to read the clock");

        failsWith(WallClockRules.clockOnlyInTheOwners(owners), of(Violators.NoClock.class, Violators.Clean.class),
            "the wall-clock owner " + V + "NoClock", "should use a Clock");
    }

    @Test
    void cleanCodePassesEveryRule() {
        JavaClasses clean = of(Violators.Clean.class);

        assertThatCode(() -> {
            WallClockRules.noIntervalBetweenReadings().check(clean);
            WallClockRules.noInstantOrdering(NO_OWNERS).check(clean);
            WallClockRules.noWallClockNow(NO_OWNERS).check(clean);
            WallClockRules.noDirectSystemTime().check(clean);
            WallClockRules.clockOnlyInTheOwners(NO_OWNERS).check(clean);
        }).doesNotThrowAnyException();
    }
}
