package org.gregochr.home.archfixtures;

import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * Classes that break (or keep) the rules about lenient mocks, outside the analysed packages so the rules themselves
 * stay green; the tests of {@code TestRules} run each rule against them to show it can fail.
 */
public final class LenientFixtures {

    private LenientFixtures() {
    }

    /** Lenient for every mock of the class. */
    @MockitoSettings(strictness = Strictness.LENIENT)
    public static class SettingsOnTheClass {
    }

    /** A strict class setting, which is allowed. */
    @MockitoSettings(strictness = Strictness.STRICT_STUBS)
    public static class StrictSettingsOnTheClass {
    }

    /** A lenient field, by the flag. */
    public static class LenientByFlag {
        @Mock(lenient = true)
        Object mock;
    }

    /** A lenient field, by the strictness. */
    public static class LenientByStrictness {
        @Mock(strictness = Mock.Strictness.LENIENT)
        Object mock;
    }

    /** An ordinary mock, which is allowed. */
    public static class PlainMock {
        @Mock
        Object mock;
    }

    /** Lenient by the static call. */
    public static class LenientByCall {
        Object make() {
            return Mockito.lenient();
        }
    }

    /** A static call that is not lenient, which is allowed. */
    public static class StrictByCall {
        Object make() {
            return Mockito.mock(Object.class);
        }
    }

    /** Lenient through the settings builder. */
    public static class LenientBySettings {
        Object make() {
            return Mockito.mock(Object.class, Mockito.withSettings().strictness(Strictness.LENIENT));
        }
    }

    /** A builder that sets something else, which is allowed. */
    public static class NamedBySettings {
        Object make() {
            return Mockito.mock(Object.class, Mockito.withSettings().name("named"));
        }
    }
}
