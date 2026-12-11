package org.gregochr.home.platform.core.testing;

import static com.tngtech.archunit.lang.SimpleConditionEvent.violated;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;

/**
 * The rules about the tests themselves that every module shares (H6e, D5). They are meant for a module's test
 * classes ({@code OnlyIncludeTests}), in one architecture test class per module, and every ban sees a direct call and
 * a method reference alike.
 *
 * <p>Mockito is matched by class <em>name</em> only, so this stays free of Mockito: a module without it can use the
 * rules, and the jar carries no Mockito types.
 */
public final class TestRules {

    private static final String CORE_TESTING = "org.gregochr.home.platform.core.testing..";
    private static final String MOCKITO = "org.mockito.Mockito";
    private static final String MOCK_SETTINGS = "org.mockito.MockSettings";
    private static final String ARGUMENT_MATCHERS = "org.mockito.ArgumentMatchers";
    private static final String MOCK = "org.mockito.Mock";
    private static final String MOCKITO_SETTINGS = "org.mockito.junit.jupiter.MockitoSettings";
    private static final String JUNIT_TAG = "org.junit.jupiter.api.Tag";
    private static final String JUNIT_TAGS = "org.junit.jupiter.api.Tags";
    private static final List<String> PACT_ANNOTATIONS = List.of("au.com.dius.pact.consumer.junit5.PactTestFor",
        "au.com.dius.pact.provider.junitsupport.Provider", "au.com.dius.pact.provider.PactVerifyProvider");

    private TestRules() {
    }

    /**
     * Every rule of this class that holds in every module, as one rule, for a module's test-rules architecture test.
     * {@link #pactTestsAreTagged()} is not part of it: it selects classes that only the modules with Pact tests have,
     * so those modules (deck-adapter, hue-service and sonos-service) add it as a rule of their own.
     *
     * @return the rule
     */
    public static ArchRule all() {
        return CompositeArchRule.of(noSleep()).and(noParking()).and(noBroadMatchers()).and(noLenient());
    }

    /**
     * A class that uses Pact (marked with {@code @PactTestFor} or {@code @Provider}, or with a method marked
     * {@code @PactVerifyProvider} or {@code @PactTestFor}) carries {@code @Tag("pact")}. It is for a module that has
     * Pact tests: where none exist the rule has nothing to check and ArchUnit fails it as empty, on purpose.
     * The build leaves the {@code pact} group out of mutation testing, and the one command that rewrites the
     * committed pacts selects it by tag, so an untagged Pact test would be mutated by PIT and missed by the command.
     * Pact is matched by <em>name</em> only, so this stays free of Pact.
     *
     * @return the rule
     */
    public static ArchRule pactTestsAreTagged() {
        return pactTestsAreTagged(PACT_ANNOTATIONS);
    }

    /**
     * The fully-qualified names of the annotations that mark a test class as a Pact test, for the module that has Pact
     * on its classpath to check them against the real classes.
     *
     * @return the names
     */
    public static List<String> pactAnnotations() {
        return PACT_ANNOTATIONS;
    }

    /**
     * The same rule for any list of marker annotations, by fully-qualified name. It is public so the rule's own
     * tests can use marker annotations of their own.
     *
     * @param markers the fully-qualified names of the marker annotations
     * @return the rule
     */
    public static ArchRule pactTestsAreTagged(List<String> markers) {
        return classes().that(use(markers)).should(carryThePactTag())
            .as("every test class that uses Pact should be tagged pact")
            .because("PIT excludes the pact group and the pact regeneration command selects it, so the tag is what "
                + "keeps the pacts current");
    }

    private static DescribedPredicate<JavaClass> use(List<String> markers) {
        return DescribedPredicate.describe("use Pact (" + String.join(", ", markers) + ")",
            type -> type.getAnnotations().stream().anyMatch(annotation -> markers.contains(
                annotation.getRawType().getName()))
                || type.getMethods().stream().anyMatch(method -> method.getAnnotations().stream()
                    .anyMatch(annotation -> markers.contains(annotation.getRawType().getName()))));
    }

    private static ArchCondition<JavaClass> carryThePactTag() {
        return new ArchCondition<>("be tagged pact") {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                if (!carriesPactTag(type, new HashSet<>())) {
                    events.add(violated(type, type.getName() + " uses Pact but is not tagged @Tag(\"pact\")"));
                }
            }
        };
    }

    /**
     * JUnit's own reading of tags: on the class, in a {@code @Tags} container, through a meta-annotation, inherited
     * from a superclass, or from the class that a nested class sits in.
     */
    private static boolean carriesPactTag(JavaClass type, Set<String> seen) {
        if (type == null || !seen.add(type.getName())) {
            return false;
        }
        return type.getAnnotations().stream().anyMatch(annotation -> isPactTag(annotation, seen))
            || type.getRawSuperclass().map(parent -> carriesPactTag(parent, seen)).orElse(false)
            || type.getEnclosingClass().map(outer -> carriesPactTag(outer, seen)).orElse(false);
    }

    private static boolean isPactTag(JavaAnnotation<?> annotation, Set<String> seen) {
        String name = annotation.getRawType().getName();
        if (JUNIT_TAG.equals(name)) {
            return annotation.get("value").map("pact"::equals).orElse(false);
        }
        if (JUNIT_TAGS.equals(name)) {
            return annotation.get("value").map(value -> value instanceof Object[] tags
                && Arrays.stream(tags).anyMatch(tag -> tag instanceof JavaAnnotation<?> inner
                    && isPactTag(inner, seen))).orElse(false);
        }
        return carriesPactTag(annotation.getRawType(), seen);
    }

    /**
     * No test sleeps: {@code Thread.sleep} and {@code TimeUnit.sleep}, called or referenced. Tests advance a manual
     * scheduler or await a condition instead.
     *
     * @return the rule
     */
    public static ArchRule noSleep() {
        return noClasses().should().accessTargetWhere(access("is Thread.sleep or TimeUnit.sleep",
                target -> "sleep".equals(target.getName())
                    && (target.getOwner().isAssignableTo(Thread.class)
                    || target.getOwner().isAssignableTo(TimeUnit.class))))
            .as("no test should sleep")
            .because("tests wait on latches and manual time, never on the clock");
    }

    /**
     * No test parks a thread itself ({@code LockSupport.park}, {@code parkNanos}, {@code parkUntil}), except the
     * fixtures in {@code org.gregochr.home.platform.core.testing}, which are the one place that waits in real time.
     * Everything else uses {@code Stubborn}, {@code Pause} or an await helper from there.
     *
     * @return the rule
     */
    public static ArchRule noParking() {
        return noClasses().that().resideOutsideOfPackage(CORE_TESTING)
            .should().accessTargetWhere(access("is LockSupport.park, parkNanos or parkUntil",
                target -> target.getName().startsWith("park") && target.getOwner().isAssignableTo(LockSupport.class)))
            .as("no test outside the core testing fixtures should park a thread")
            .because("real-time waits live in Stubborn, Pause and the await helpers, so each is written once");
    }

    /**
     * No test uses a broad Mockito matcher: any method starting {@code any} on {@code ArgumentMatchers} or a type
     * that extends it, so {@code Mockito.any()} counts.
     *
     * @return the rule
     */
    public static ArchRule noBroadMatchers() {
        return noClasses().should().accessTargetWhere(access("is an any matcher of Mockito",
                target -> target.getName().startsWith("any") && target.getOwner().isAssignableTo(ARGUMENT_MATCHERS)))
            .as("no test should use a broad Mockito matcher")
            .because("tests use exact arguments and verifyNoMoreInteractions; Mockito.any() is ArgumentMatchers.any()");
    }

    /**
     * No test makes a mock lenient, by any of four routes: {@code Mockito.lenient()}, {@code @MockitoSettings} with
     * a lenient strictness, a {@code @Mock} field that is lenient, or {@code MockSettings.strictness(..)}.
     *
     * @return the rule
     */
    public static ArchRule noLenient() {
        ArchRule call = noClasses().should().accessTargetWhere(access("is Mockito.lenient",
                target -> "lenient".equals(target.getName()) && target.getOwner().isAssignableTo(MOCKITO)))
            .as("no test should call Mockito.lenient()");
        ArchRule onAClass = noClasses().should().beAnnotatedWith(makingMocksLenient(MOCKITO_SETTINGS))
            .as("no test class should set lenient strictness with @MockitoSettings")
            .because("@MockitoSettings(strictness = LENIENT) makes every mock of the class lenient");
        ArchRule onAField = classes().should(haveNoLenientMockField())
            .as("no test field should be a lenient @Mock")
            .because("@Mock(strictness = LENIENT) and @Mock(lenient = true) make that mock lenient");
        ArchRule bySettings = noClasses().should().accessTargetWhere(access("is MockSettings.strictness",
                target -> "strictness".equals(target.getName()) && target.getOwner().isAssignableTo(MOCK_SETTINGS)))
            .as("no test should relax strictness with withSettings().strictness(..)")
            .because("withSettings().strictness(...) is the lenient mock call by another name");
        return CompositeArchRule.of(call).and(onAClass).and(onAField).and(bySettings)
            .because("a mock that is not used strictly hides a test that does not test");
    }

    /**
     * Looks at the fields of every class, so a test set with no fields at all is not an empty selection (as
     * {@code noFields()} would make it).
     */
    private static ArchCondition<JavaClass> haveNoLenientMockField() {
        DescribedPredicate<JavaAnnotation<?>> lenientMock = makingMocksLenient(MOCK);
        return new ArchCondition<>("have no field that is a lenient @Mock") {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                for (JavaField field : type.getFields()) {
                    if (field.getAnnotations().stream().anyMatch(lenientMock)) {
                        events.add(violated(field, field.getDescription() + " is a lenient @Mock"));
                    }
                }
            }
        };
    }

    /** An annotation of the type that sets the strictness to LENIENT, or {@code lenient} to true. */
    private static DescribedPredicate<JavaAnnotation<?>> makingMocksLenient(String type) {
        String simpleName = type.substring(type.lastIndexOf('.') + 1);
        return DescribedPredicate.describe("@" + simpleName + " that makes mocks lenient",
            annotation -> annotation.getRawType().getName().equals(type)
                && (annotation.get("strictness").map(value -> value.toString().contains("LENIENT")).orElse(false)
                    || annotation.get("lenient").map(Boolean.TRUE::equals).orElse(false)));
    }

    private static DescribedPredicate<JavaAccess<?>> access(String description, Predicate<AccessTarget> test) {
        return DescribedPredicate.describe(description, access -> test.test(access.getTarget()));
    }
}
