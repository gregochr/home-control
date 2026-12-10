package org.gregochr.home.platform.core.testing;

import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.archfixtures.service.Neutral;
import org.junit.jupiter.api.Test;

/**
 * {@link ServiceRules#codingRules()} is the four general coding rules. They are ArchUnit's own, so what is shown here
 * is that the composite holds each of the four (a violator of each would be a class that prints, throws a bare
 * exception or logs through the JDK, which the build's own linters would then flag), and that it passes for a clean
 * class.
 */
class CodingRulesBiteTest {

    private static final List<ArchRule> FOUR = List.of(NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS,
        NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS, NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING,
        NO_CLASSES_SHOULD_USE_FIELD_INJECTION);

    @Test
    void theCompositeHoldsEachOfTheFourGeneralCodingRules() {
        String description = ServiceRules.codingRules().getDescription();

        assertThat(FOUR).hasSize(4).allSatisfy(rule -> assertThat(description).contains(rule.getDescription()));
    }

    @Test
    void aCleanClassPassesAllFour() {
        RuleBites.assertAccepts(ServiceRules.codingRules(), Neutral.class);
    }
}
