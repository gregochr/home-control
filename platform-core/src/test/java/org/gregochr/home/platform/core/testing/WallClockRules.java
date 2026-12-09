package org.gregochr.home.platform.core.testing;

import static com.tngtech.archunit.base.DescribedPredicate.and;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;

/**
 * The rules that keep elapsed time on the monotonic ticker (H3): every module's {@code src/main} is held to the same
 * four bans, with a named list of wall-clock owners where the wall clock is the point.
 *
 * <p>The wall clock jumps (an NTP step, a manual change, a VM resume), so it only ever says what time it is, for
 * timestamps that people read and for the few judgements that really are about the calendar. How long something
 * took, and when it is due, is measured on {@code Ticker} through {@code Deadline}. The bans:
 * <ul>
 * <li>{@code Duration.between(Temporal, Temporal)}, which turns two wall-clock readings into a length of time;</li>
 * <li>{@code Instant.isBefore}, {@code isAfter} and {@code compareTo}, which order two wall-clock readings;</li>
 * <li>{@code System.nanoTime()} and {@code System.currentTimeMillis()}, which are read through {@code Ticker} and
 *     the wall {@code Clock} instead;</li>
 * <li>the {@code java.time.Clock} type: declaring it, calling a method that takes or returns it, or using its
 *     statics.</li>
 * </ul>
 * The two Instant and Clock bans do not apply to a wall-clock owner. An owner is a fully qualified class name (its
 * nested classes count too) with a one-line reason; an owner that does not exist, or no longer uses a clock, fails
 * its own rule, so the list cannot go stale. There is no empty-rule allowance, freezing or suppression.
 */
public final class WallClockRules {

    private static final String TICKER = "org.gregochr.home.platform.core.time.Ticker";
    private static final Set<String> NATIVE_TIME = Set.of("nanoTime", "currentTimeMillis");
    private static final DescribedPredicate<JavaClass> CLOCK = assignableTo(Clock.class);

    private WallClockRules() {
    }

    /**
     * Bans {@code Duration.between(Temporal, Temporal)} everywhere.
     *
     * @return the rule
     */
    public static ArchRule noDurationBetween() {
        return noClasses().should().callMethodWhere(and(target(owner(equivalentTo(Duration.class))),
                target(name("between"))))
            .as("no class should measure a length of time with Duration.between")
            .because("two wall-clock readings jump with the clock; measure on the Ticker through a Deadline");
    }

    /**
     * Bans ordering two instants, outside the owners.
     *
     * @param owners the wall-clock owners, by fully qualified class name, each with its reason
     * @return the rule
     */
    public static ArchRule noInstantOrdering(Map<String, String> owners) {
        return noClasses().that(notOwnedBy(owners)).should().callMethodWhere(and(
                target(owner(equivalentTo(Instant.class))),
                target(nameMatching("isBefore|isAfter|compareTo"))))
            .as("no class outside the wall-clock owners should order two Instants")
            .because("ordering wall-clock readings is how a clock step becomes a wrong decision");
    }

    /**
     * Bans reading {@code System.nanoTime()} and {@code System.currentTimeMillis()} directly, anywhere in the
     * module. The one monotonic source is {@code Ticker}, the only class that may read them.
     *
     * @return the rule
     */
    public static ArchRule noDirectSystemTime() {
        return noClasses().that().doNotHaveFullyQualifiedName(TICKER)
            .should().accessTargetWhere(DescribedPredicate.<JavaAccess<?>>describe(
                "is System.nanoTime or System.currentTimeMillis", access -> access.getTarget().getOwner()
                    .isEquivalentTo(System.class) && NATIVE_TIME.contains(access.getTarget().getName())))
            .as("no class should read System.nanoTime or System.currentTimeMillis directly")
            .because("the monotonic source is Ticker, and wall time comes from the injected Clock");
    }

    /**
     * Bans the {@code java.time.Clock} type outside the owners, and requires every owner to exist and to use it.
     *
     * @param owners the wall-clock owners, by fully qualified class name, each with its reason
     * @return the rule
     */
    public static ArchRule clockOnlyInTheOwners(Map<String, String> owners) {
        ArchRule declares = noClasses().that(notOwnedBy(owners)).should().dependOnClassesThat(CLOCK)
            .as("no class outside the wall-clock owners should depend on java.time.Clock");
        ArchRule handsOver = noClasses().that(notOwnedBy(owners)).should().callMethodWhere(handlesAClock())
            .as("no class outside the wall-clock owners should call a method that takes or returns a Clock");
        List<ArchRule> all = new ArrayList<>(List.of(declares, handsOver));
        new TreeMap<>(owners).forEach((owner, reason) -> all.add(classes().that().haveFullyQualifiedName(owner)
            .should().dependOnClassesThat(CLOCK).orShould().callMethodWhere(handlesAClock())
            .as("the wall-clock owner " + owner + " (" + reason + ") should use a Clock")));
        CompositeArchRule rule = CompositeArchRule.of(all.get(0));
        for (ArchRule next : all.subList(1, all.size())) {
            rule = rule.and(next);
        }
        return rule;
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
