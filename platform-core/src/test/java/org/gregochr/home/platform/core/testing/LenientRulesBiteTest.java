package org.gregochr.home.platform.core.testing;

import org.gregochr.home.archfixtures.LenientFixtures;
import org.junit.jupiter.api.Test;

/** {@link TestRules#noLenient()} fails for each of the four ways of making a mock lenient, and not for strict ones. */
class LenientRulesBiteTest {

    @Test
    void theLenientStaticCallIsRefused() {
        RuleBites.rejects(TestRules.noLenient(), "calls method <org.mockito.Mockito.lenient()>",
            LenientFixtures.LenientByCall.class, LenientFixtures.StrictByCall.class);
    }

    @Test
    void aLenientSettingsAnnotationOnAClassIsRefusedAndAStrictOneIsNot() {
        RuleBites.rejects(TestRules.noLenient(), "MockitoSettings", LenientFixtures.SettingsOnTheClass.class,
            LenientFixtures.StrictSettingsOnTheClass.class);
        RuleBites.accepts(TestRules.noLenient(), LenientFixtures.StrictSettingsOnTheClass.class);
    }

    @Test
    void aLenientMockFieldIsRefusedByEitherSpellingAndAPlainOneIsNot() {
        RuleBites.rejects(TestRules.noLenient(), "lenient @Mock", LenientFixtures.LenientByFlag.class,
            LenientFixtures.PlainMock.class);
        RuleBites.rejects(TestRules.noLenient(), "lenient @Mock", LenientFixtures.LenientByStrictness.class,
            LenientFixtures.PlainMock.class);
        RuleBites.accepts(TestRules.noLenient(), LenientFixtures.PlainMock.class);
    }

    @Test
    void relaxingStrictnessThroughTheSettingsBuilderIsRefusedAndOtherSettingsAreNot() {
        RuleBites.rejects(TestRules.noLenient(), "calls method <org.mockito.MockSettings.strictness(",
            LenientFixtures.LenientBySettings.class, LenientFixtures.NamedBySettings.class);
        RuleBites.accepts(TestRules.noLenient(), LenientFixtures.NamedBySettings.class);
    }

    @Test
    void theCombinedRuleRefusesALenientMockToo() {
        RuleBites.rejects(TestRules.all(), "calls method <org.mockito.Mockito.lenient()>",
            LenientFixtures.LenientByCall.class, LenientFixtures.StrictByCall.class);
    }
}
