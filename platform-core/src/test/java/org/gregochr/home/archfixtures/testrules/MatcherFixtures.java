package org.gregochr.home.archfixtures.testrules;

import java.util.function.IntSupplier;
import java.util.function.Supplier;

import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

/**
 * Classes that use Mockito matchers, outside the analysed packages; the tests of {@code TestRules} run the matcher
 * rule against them to show it can fail.
 */
public final class MatcherFixtures {

    private MatcherFixtures() {
    }

    /** Uses {@code Mockito.any()}, which a rule written for {@code ArgumentMatchers} alone would miss. */
    public static class AnyFromMockito {
        /** Calls it. */
        public String match() {
            return Mockito.any(String.class);
        }
    }

    /** Uses {@code ArgumentMatchers.anyString()}. */
    public static class AnyFromArgumentMatchers {
        /** Calls it. */
        public String match() {
            return ArgumentMatchers.anyString();
        }
    }

    /** Uses a reference to {@code ArgumentMatchers.anyInt}. */
    public static class AnyByReference {
        /** The reference. */
        public final IntSupplier matcher = ArgumentMatchers::anyInt;
    }

    /** Uses an exact matcher, which is allowed. */
    public static class ExactMatcher {
        /** Calls it. */
        public String match() {
            return ArgumentMatchers.eq("exact");
        }

        /** A reference to another allowed method. */
        public final Supplier<Object> mock = () -> Mockito.mock(Object.class);
    }
}
