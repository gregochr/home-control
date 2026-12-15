package org.gregochr.home.platform.core.testing;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.domain.properties.HasOwner;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.state.StateStore;

/**
 * The architecture rules every device service shares (H6e, D5), so a new service states its design in a few lines and
 * cannot drift from the others. Each rule takes the service's root package, for example
 * {@code org.gregochr.home.hue}, and is meant for the service's main code ({@code DoNotIncludeTests}).
 *
 * <p>The starter's packages are named as strings, never as classes, so this stays free of the starter and of Spring.
 * Types are matched by their exact fully qualified name, with their nested types ({@code Name$...}) where a nested
 * type is part of the thing named; never by simple name, so a class that happens to share one cannot slip through
 * or be caught by mistake. No rule allows an empty selection, freezes or suppresses.
 */
public final class ServiceRules {

    private static final String HOME = "org.gregochr.home";
    private static final String PLATFORM = HOME + ".platform";
    private static final String SPRING = "org.springframework..";
    private static final String STARTER_WEB = PLATFORM + ".web..";
    private static final String CONFIG = "config";

    private ServiceRules() {
    }

    /**
     * No class may depend on any other part of {@code org.gregochr.home} except {@code platform} and the service's
     * own packages: a service never calls another, and a client or the starter never reaches into one.
     *
     * @param base the service's root package, a direct child of {@code org.gregochr.home}
     * @return the rule
     * @throws IllegalArgumentException if {@code base} is not a direct child of {@code org.gregochr.home}
     */
    public static ArchRule noSiblingServices(String base) {
        String name = base.startsWith(HOME + ".") ? base.substring(HOME.length() + 1) : "";
        if (name.isEmpty() || name.contains(".")) {
            throw new IllegalArgumentException(
                "the base must be a direct child of " + HOME + ", for example " + HOME + ".hue, not " + base);
        }
        return noClasses().should().dependOnClassesThat(
                resideInAPackage(HOME + "..").and(DescribedPredicate.not(resideInAnyPackage(PLATFORM + "..",
                    base + ".."))))
            .as("no class of " + base + " should depend on another part of " + HOME + " but platform")
            .because("services never call each other; anything that combines devices is a client");
    }

    /**
     * Only the named packages of the service may use Spring.
     *
     * @param base the service's root package
     * @param subPackages the packages of the service, relative to {@code base}, that may (for example
     *     {@code api}, {@code config})
     * @return the rule
     */
    public static ArchRule springOnlyIn(String base, String... subPackages) {
        String[] allowed = packages(base, subPackages);
        return noClasses().that().resideOutsideOfPackages(allowed)
            .should().dependOnClassesThat().resideInAPackage(SPRING)
            .as("no class outside " + String.join(", ", allowed) + " should depend on Spring")
            .because("the rest of the service is plain Java, so it can be tested without a container");
    }

    /**
     * Only the named packages of the service may touch the starter's {@code web} package.
     *
     * @param base the service's root package
     * @param subPackages the packages of the service, relative to {@code base}, that may
     * @return the rule
     */
    public static ArchRule starterWebOnlyIn(String base, String... subPackages) {
        String[] allowed = packages(base, subPackages);
        return noClasses().that().resideOutsideOfPackages(allowed)
            .should().dependOnClassesThat().resideInAPackage(STARTER_WEB)
            .as("no class outside " + String.join(", ", allowed) + " should depend on the starter's web package")
            .because("the starter is the web layer of the service, so only its endpoints and wiring touch it");
    }

    /**
     * The four general coding rules, as one rule: no standard streams, no generic exceptions, no
     * {@code java.util.logging} and no field injection.
     *
     * @return the rule
     */
    public static ArchRule codingRules() {
        return CompositeArchRule.of(NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS)
            .and(NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS)
            .and(NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING)
            .and(NO_CLASSES_SHOULD_USE_FIELD_INJECTION);
    }

    /**
     * Only the service's {@code config} package and its one assembler may use {@link DeviceReports}, so one lock can
     * order every publication. The assembler is matched by its exact name: its nested classes are not exempt.
     *
     * @param base the service's root package
     * @param assembler the one class, inside {@code base}, that reports what the device layer learns
     * @return the rule
     * @throws IllegalArgumentException if the assembler is not inside {@code base}
     */
    public static ArchRule deviceReportsOnlyIn(String base, Class<?> assembler) {
        requireInside(base, assembler.getName());
        DescribedPredicate<JavaClass> allowed = resideInAPackage(base + "." + CONFIG + "..")
            .or(named(Set.of(assembler.getName()), false));
        return onlyThese(DeviceReports.class, allowed, base, CONFIG + " and " + assembler.getSimpleName(),
            "only the assembler reports what the device layer learns, so one lock can order every publication");
    }

    /**
     * Only the service's {@code config} and {@code api} packages, and its one class that enqueues commands, may use
     * {@link CommandQueues}: device state reaches the queues only through {@link DeviceReports}, under the service's
     * publication lock, and a runner reaches the applied ledger through its context, never the queues. The class is
     * matched by its exact name: its nested classes may not.
     *
     * @param base the service's root package
     * @param commands the one class, inside {@code base}, that enqueues commands
     * @return the rule
     * @throws IllegalArgumentException if the class is not inside {@code base}
     */
    public static ArchRule commandQueuesOnlyIn(String base, Class<?> commands) {
        return onlyTheseDependOn(CommandQueues.class, base, Set.of(commands), Set.of(CONFIG, "api"),
            "device state reaches the queues only through DeviceReports, under the service's publication lock");
    }

    /**
     * Only the service's {@code config} package may use {@link RampRunner}: the starter builds the runner when the
     * service supplies a pacer, and no service class constructs it or reaches for it (STEP-9 2.3).
     *
     * @param base the service's root package
     * @return the rule
     */
    public static ArchRule rampRunnerOnlyIn(String base) {
        return onlyTheseDependOn(RampRunner.class, base, Set.of(), Set.of(CONFIG),
            "the starter builds the ramp runner from the service's pacer; a service never constructs one");
    }

    /**
     * No class of the service constructs a {@link RampRunner}, the {@code config} package included: the starter builds
     * the one runner when the service supplies a pacer, and a second runner would issue every point twice.
     *
     * @param base the service's root package
     * @return the rule
     */
    public static ArchRule noServiceClassConstructsTheRampRunner(String base) {
        return noClasses().that().resideInAPackage(base + "..")
            .should().callConstructorWhere(JavaCall.Predicates.target(HasOwner.Predicates.With.owner(
                HasName.Predicates.name(RampRunner.class.getName()))))
            .as("no class of " + base + " should construct the ramp runner")
            .because("the starter builds the one runner; a second would issue every point twice");
    }

    /**
     * Only the service's {@code config} package may use the {@link RampPacer}: the pacer is wired in one place, where
     * the starter and a reader find it.
     *
     * @param base the service's root package
     * @return the rule
     */
    public static ArchRule rampPolicyBeansOnlyIn(String base) {
        return onlyTheseDependOn(RampPacer.class, base, Set.of(), Set.of(CONFIG),
            "the pacer is wired in one place, where the starter and a reader find it");
    }

    /**
     * The same rule for the {@link RampWatch}.
     *
     * @param base the service's root package
     * @return the rule
     */
    public static ArchRule rampWatchBeanOnlyIn(String base) {
        return onlyTheseDependOn(RampWatch.class, base, Set.of(), Set.of(CONFIG),
            "the watch is wired in one place, where the starter and a reader find it");
    }

    /**
     * Only the service's {@code config} and {@code api} packages may use {@link StateStore}: what a device reports
     * reaches the store only through {@link DeviceReports}, and only endpoints read it.
     *
     * @param base the service's root package
     * @return the rule
     */
    public static ArchRule stateStoreOnlyIn(String base) {
        return onlyTheseDependOn(StateStore.class, base, Set.of(), Set.of(CONFIG, "api"),
            "what a device reports reaches the store only through DeviceReports; only endpoints read it");
    }

    /**
     * Only the named packages and classes of the service may depend on a type and its nested types.
     *
     * @param target the type that is restricted, matched by exact name and its nested types
     * @param base the service's root package
     * @param classes classes inside {@code base} that may too, matched by exact name (their nested classes may not)
     * @param subPackages the packages of the service, relative to {@code base}, that may
     * @param because why
     * @return the rule
     * @throws IllegalArgumentException if a class is not inside {@code base}
     */
    public static ArchRule onlyTheseDependOn(Class<?> target, String base, Set<Class<?>> classes,
        Set<String> subPackages, String because) {
        Set<String> names = classes.stream().map(Class::getName).collect(Collectors.toSet());
        names.forEach(name -> requireInside(base, name));
        String[] inside = packages(base, subPackages.toArray(String[]::new));
        DescribedPredicate<JavaClass> allowed = resideInAnyPackage(inside).or(named(names, false));
        String who = Stream.concat(subPackages.stream(), classes.stream().map(Class::getSimpleName))
            .sorted().collect(Collectors.joining(", "));
        return onlyThese(target, allowed, base, who, because);
    }

    private static ArchRule onlyThese(Class<?> target, DescribedPredicate<JavaClass> allowed, String base,
        String who, String because) {
        return noClasses().that(DescribedPredicate.not(allowed))
            .should().dependOnClassesThat(named(Set.of(target.getName()), true))
            .as("no class of " + base + " but " + who + " should depend on " + target.getSimpleName())
            .because(because);
    }

    /** The exact names, and the nested types of each where asked ({@code Name$...}, a prefix and not a pattern). */
    private static DescribedPredicate<JavaClass> named(Set<String> names, boolean withNested) {
        return DescribedPredicate.describe(
            "named " + names.stream().sorted().collect(Collectors.joining(", ")) + (withNested ? " or nested" : ""),
            type -> names.stream().anyMatch(
                name -> type.getName().equals(name) || withNested && type.getName().startsWith(name + "$")));
    }

    private static void requireInside(String base, String name) {
        if (!name.startsWith(base + ".")) {
            throw new IllegalArgumentException(name + " is not inside " + base);
        }
    }

    private static String[] packages(String base, String... subPackages) {
        if (subPackages.length == 0) {
            throw new IllegalArgumentException("name at least one package of " + base);
        }
        return Arrays.stream(subPackages).map(sub -> base + "." + sub + "..").toArray(String[]::new);
    }
}
