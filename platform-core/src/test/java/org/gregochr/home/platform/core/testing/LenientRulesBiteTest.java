package org.gregochr.home.platform.core.testing;

import org.gregochr.home.archfixtures.LenientFixtures;
import org.junit.jupiter.api.Test;

/** {@link TestRules#noLenient()} fails for each of the four ways of making a mock lenient, and not for strict ones. */
class LenientRulesBiteTest {

    @Test
    void theLenientStaticCallIsRefused() {
        RuleBites.assertRejects(TestRules.noLenient(), "calls method <org.mockito.Mockito.lenient()>",
            LenientFixtures.LenientByCall.class, LenientFixtures.StrictByCall.class);
    }

    @Test
    void aLenientSettingsAnnotationOnAClassIsRefusedAndAStrictOneIsNot() {
        RuleBites.assertRejects(
            TestRules.noLenient(), "is annotated with @MockitoSettings", LenientFixtures.SettingsOnTheClass.class,
            LenientFixtures.StrictSettingsOnTheClass.class);
        RuleBites.assertAccepts(TestRules.noLenient(), LenientFixtures.StrictSettingsOnTheClass.class);
    }

    @Test
    void aLenientMockFieldIsRefusedByEitherSpellingAndAPlainOneIsNot() {
        RuleBites.assertRejects(TestRules.noLenient(), "is a lenient @Mock", LenientFixtures.LenientByFlag.class,
            LenientFixtures.PlainMock.class);
        RuleBites.assertRejects(TestRules.noLenient(), "is a lenient @Mock", LenientFixtures.LenientByStrictness.class,
            LenientFixtures.PlainMock.class);
        RuleBites.assertAccepts(TestRules.noLenient(), LenientFixtures.PlainMock.class);
    }

    @Test
    void relaxingStrictnessThroughTheSettingsBuilderIsRefusedAndOtherSettingsAreNot() {
        RuleBites.assertRejects(TestRules.noLenient(), "calls method <org.mockito.MockSettings.strictness(",
            LenientFixtures.LenientBySettings.class, LenientFixtures.NamedBySettings.class);
        RuleBites.assertAccepts(TestRules.noLenient(), LenientFixtures.NamedBySettings.class);
    }

    @Test
    void theCombinedRuleRefusesALenientMockToo() {
        RuleBites.assertRejects(TestRules.all(), "calls method <org.mockito.Mockito.lenient()>",
            LenientFixtures.LenientByCall.class, LenientFixtures.StrictByCall.class);
    }
}
