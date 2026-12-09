package org.gregochr.home.platform.core.testing;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;

/**
 * The rules that keep elapsed time on the monotonic ticker (H3): every module's {@code src/main} is held to the same
 * bans, with a named list of wall-clock owners where the wall clock is the point.
 *
 * <p>The wall clock jumps (an NTP step, a manual change, a VM resume), so it only ever says what time it is, for
 * timestamps that people read and for the few judgements that really are about the calendar. How long something
 * took, and when it is due, is measured on {@code Ticker} through {@code Deadline}. What is enforced, exactly:
 * <ul>
 * <li>{@link #noIntervalBetweenReadings()}, everywhere: {@code Duration.between}, {@code ChronoUnit.between} (any
 *     {@code TemporalUnit.between}) and {@code until} on any {@code java.time} temporal, which turn two readings
 *     into a length of time;</li>
 * <li>{@link #noInstantOrdering}: {@code Instant.isBefore}, {@code isAfter} and {@code compareTo}, outside the
 *     owners;</li>
 * <li>{@link #noWallClockNow}: {@code now(..)} on any class in {@code java.time} ({@code Instant.now()},
 *     {@code LocalDateTime.now()} and so on), outside the owners;</li>
 * <li>{@link #noDirectSystemTime()}: {@code System.nanoTime()} and {@code System.currentTimeMillis()}, in every class
 *     except {@code Ticker};</li>
 * <li>{@link #clockOnlyInTheOwners}: the {@code Clock} and {@code InstantSource} types, outside the owners:
 *     depending on one, or calling a method that takes or returns one.</li>
 * </ul>
 * Every ban sees a direct call and a method reference alike. <b>Not enforced</b>, because bytecode cannot show it
 * reliably: ordering instants through a {@code Comparator} or a generic {@code Comparable.compareTo}, and doing
 * arithmetic on epoch numbers that were read through an owner. Review catches those.
 *
 * <p>An owner is a fully qualified class name (its nested classes count too) with a one-line reason. An owner that
 * does not exist, or no longer uses a clock, fails its own rule, so the list cannot go stale. There is no
 * empty-rule allowance, freezing or suppression.
 */
public final class WallClockRules {

    private static final String TICKER = "org.gregochr.home.platform.core.time.Ticker";
    private static final Set<String> NATIVE_TIME = Set.of("nanoTime", "currentTimeMillis");
    private static final Set<String> ORDERING = Set.of("isBefore", "isAfter", "compareTo");
    private static final DescribedPredicate<JavaClass> CLOCK = assignableTo(InstantSource.class);

    private WallClockRules() {
    }

    /**
     * Bans measuring a length of time from two readings, everywhere: {@code Duration.between}, any
     * {@code TemporalUnit.between} and {@code until} on a {@code java.time} temporal.
     *
     * @return the rule
     */
    public static ArchRule noIntervalBetweenReadings() {
        return noClasses().should().accessTargetWhere(access("is Duration.between, TemporalUnit.between or until",
                target -> "between".equals(target.getName()) && isOneOf(target, Duration.class, TemporalUnit.class)
                    || "until".equals(target.getName()) && isOneOf(target, Temporal.class)))
            .as("no class should measure a length of time from two readings")
            .because("two wall-clock readings jump with the clock; measure on the Ticker through a Deadline");
    }

    /**
     * Bans ordering two instants, outside the owners.
     *
     * @param owners the wall-clock owners, by fully qualified class name, each with its reason
     * @return the rule
     */
    public static ArchRule noInstantOrdering(Map<String, String> owners) {
        return noClasses().that(notOwnedBy(owners)).should().accessTargetWhere(access(
                "is Instant.isBefore, isAfter or compareTo",
                target -> ORDERING.contains(target.getName()) && target.getOwner().isEquivalentTo(Instant.class)))
            .as("no class outside the wall-clock owners should order two Instants")
            .because("ordering wall-clock readings is how a clock step becomes a wrong decision");
    }

    /**
     * Bans {@code now(..)} on any {@code java.time} class, outside the owners.
     *
     * @param owners the wall-clock owners, by fully qualified class name, each with its reason
     * @return the rule
     */
    public static ArchRule noWallClockNow(Map<String, String> owners) {
        return noClasses().that(notOwnedBy(owners)).should().accessTargetWhere(access("is now() on a java.time class",
                target -> "now".equals(target.getName()) && "java.time".equals(target.getOwner().getPackageName())))
            .as("no class outside the wall-clock owners should read now() from a java.time class")
            .because("the time comes from the injected Clock, and only an owner reads it");
    }

    /**
     * Bans reading {@code System.nanoTime()} and {@code System.currentTimeMillis()} directly, in every class except
     * {@code Ticker}, which is the one monotonic source.
     *
     * @return the rule
     */
    public static ArchRule noDirectSystemTime() {
        return noClasses().that().doNotHaveFullyQualifiedName(TICKER)
            .should().accessTargetWhere(access("is System.nanoTime or System.currentTimeMillis",
                target -> NATIVE_TIME.contains(target.getName()) && target.getOwner().isEquivalentTo(System.class)))
            .as("no class should read System.nanoTime or System.currentTimeMillis directly")
            .because("the monotonic source is Ticker, and wall time comes from the injected Clock");
    }

    /**
     * Bans the {@code Clock} and {@code InstantSource} types outside the owners, and requires every owner to exist
     * and to use one.
     *
     * @param owners the wall-clock owners, by fully qualified class name, each with its reason
     * @return the rule
     */
    public static ArchRule clockOnlyInTheOwners(Map<String, String> owners) {
        ArchRule declares = noClasses().that(notOwnedBy(owners)).should().dependOnClassesThat(CLOCK)
            .as("no class outside the wall-clock owners should depend on Clock or InstantSource");
        ArchRule handsOver = noClasses().that(notOwnedBy(owners)).should().callMethodWhere(handlesAClock())
            .as("no class outside the wall-clock owners should call a method that takes or returns a Clock");
        List<ArchRule> all = new ArrayList<>(List.of(declares, handsOver));
        new TreeMap<>(owners).forEach((owner, reason) -> all.add(classes().that().haveFullyQualifiedName(owner)
            .should(ArchCondition.from(usesAClock()))
            .as("the wall-clock owner " + owner + " (" + reason + ") should use a Clock")));
        CompositeArchRule rule = CompositeArchRule.of(all.get(0));
        for (ArchRule next : all.subList(1, all.size())) {
            rule = rule.and(next);
        }
        return rule;
    }

    private static boolean isOneOf(AccessTarget target, Class<?>... types) {
        for (Class<?> type : types) {
            if (target.getOwner().isAssignableTo(type)) {
                return true;
            }
        }
        return false;
    }

    private static DescribedPredicate<JavaAccess<?>> access(String description, Predicate<AccessTarget> test) {
        return DescribedPredicate.describe(description, access -> test.test(access.getTarget()));
    }

    private static DescribedPredicate<JavaClass> usesAClock() {
        DescribedPredicate<JavaMethodCall> handles = handlesAClock();
        return DescribedPredicate.describe("use a Clock", type ->
            type.getDirectDependenciesFromSelf().stream()
                .anyMatch(dependency -> CLOCK.test(dependency.getTargetClass()))
                || type.getMethodCallsFromSelf().stream().anyMatch(handles));
    }

    private static DescribedPredicate<JavaMethodCall> handlesAClock() {
        return DescribedPredicate.describe("takes or returns a Clock", call ->
            CLOCK.test(call.getTarget().getRawReturnType())
                || call.getTarget().getRawParameterTypes().stream().anyMatch(CLOCK));
    }

    private static DescribedPredicate<JavaClass> notOwnedBy(Map<String, String> owners) {
        return DescribedPredicate.describe("are not a wall-clock owner " + new TreeMap<>(owners).keySet(),
            type -> owners.keySet().stream()
                .noneMatch(owner -> type.getName().equals(owner) || type.getName().startsWith(owner + "$")));
    }
}
