package org.gregochr.home.deck;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.archfixtures.LenientFixtures;
import org.junit.jupiter.api.Test;

/** The rules for tests can fail: each one is run against a class that breaks it, and one that does not. */
class DeckTestRulesTest {

    private static JavaClasses of(Class<?> fixture) {
        return new ClassFileImporter().importClasses(fixture);
    }

    private static void rejects(ArchRule rule, Class<?> fixture) {
        assertThatThrownBy(() -> rule.check(of(fixture))).isInstanceOf(AssertionError.class);
    }

    private static void accepts(ArchRule rule, Class<?> fixture) {
        assertThatCode(() -> rule.check(of(fixture))).doesNotThrowAnyException();
    }

    @Test
    void aLenientSettingsAnnotationOnAClassIsRefusedAndAStrictOneIsNot() {
        rejects(DeckTestRulesArchitectureTest.TESTS_DO_NOT_SET_LENIENT_STRICTNESS_ON_A_CLASS,
            LenientFixtures.SettingsOnTheClass.class);
        accepts(DeckTestRulesArchitectureTest.TESTS_DO_NOT_SET_LENIENT_STRICTNESS_ON_A_CLASS,
            LenientFixtures.StrictSettingsOnTheClass.class);
    }

    @Test
    void aLenientMockFieldIsRefusedByEitherSpellingAndAPlainOneIsNot() {
        rejects(DeckTestRulesArchitectureTest.TESTS_DO_NOT_DECLARE_LENIENT_MOCKS, LenientFixtures.LenientByFlag.class);
        rejects(DeckTestRulesArchitectureTest.TESTS_DO_NOT_DECLARE_LENIENT_MOCKS,
            LenientFixtures.LenientByStrictness.class);
        accepts(DeckTestRulesArchitectureTest.TESTS_DO_NOT_DECLARE_LENIENT_MOCKS, LenientFixtures.PlainMock.class);
    }

    @Test
    void relaxingStrictnessThroughTheSettingsBuilderIsRefusedAndOtherSettingsAreNot() {
        rejects(DeckTestRulesArchitectureTest.TESTS_DO_NOT_RELAX_STRICTNESS_WITH_SETTINGS,
            LenientFixtures.LenientBySettings.class);
        accepts(DeckTestRulesArchitectureTest.TESTS_DO_NOT_RELAX_STRICTNESS_WITH_SETTINGS,
            LenientFixtures.NamedBySettings.class);
    }
}
