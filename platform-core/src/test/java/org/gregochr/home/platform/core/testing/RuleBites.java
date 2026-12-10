package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.assertj.core.api.AbstractStringAssert;

/**
 * Shows that an architecture rule bites: it fails for a class that breaks it, naming the class and the violation, and
 * passes for classes that do not. Every module's rule tests use it, with fixtures that live outside every analysed
 * package (under {@code org.gregochr.home.archfixtures}), so the rules themselves stay green.
 *
 * <p>A rule that selected no class at all would fail with "failed to check any classes"; that is a failure of the
 * test, never an acceptable result, so a passing fixture set must include a class the rule looks at.
 */
public final class RuleBites {

    private static final String EMPTY = "failed to check any classes";

    private RuleBites() {
    }

    /**
     * Checks the rule against the classes and expects it to fail: the failure names the offender and the violation,
     * and none of the bystanders (classes imported with it that the rule lets through).
     *
     * @param rule the rule
     * @param violation text the failure must contain, such as {@code has type <...DeviceReports>}
     * @param offender the class that breaks the rule
     * @param bystanders classes imported with it that do not break the rule
     */
    public static void assertRejects(ArchRule rule, String violation, Class<?> offender, Class<?>... bystanders) {
        assertThat(rule.getDescription()).as("the expected text must be the violation's, not the rule's own")
            .doesNotContain(violation);
        AbstractStringAssert<?> message = assertThatThrownBy(() -> rule.check(imported(offender, bystanders)))
            .isInstanceOf(AssertionError.class)
            .message();
        message.contains(offender.getName()).contains(violation).doesNotContain(EMPTY);
        for (Class<?> bystander : bystanders) {
            message.doesNotContain(bystander.getName() + ".").doesNotContain(bystander.getName() + ">");
        }
    }

    /**
     * Checks the rule against the classes and expects it to pass, having looked at at least one of them.
     *
     * @param rule the rule
     * @param first a class that does not break the rule
     * @param more others
     */
    public static void assertAccepts(ArchRule rule, Class<?> first, Class<?>... more) {
        assertThatCode(() -> rule.check(imported(first, more))).doesNotThrowAnyException();
    }

    private static JavaClasses imported(Class<?> first, Class<?>... more) {
        Class<?>[] all = new Class<?>[more.length + 1];
        all[0] = first;
        System.arraycopy(more, 0, all, 1, more.length);
        return new ClassFileImporter().importClasses(Arrays.asList(all));
    }
}
