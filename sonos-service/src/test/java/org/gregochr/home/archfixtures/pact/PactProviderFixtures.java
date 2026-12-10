package org.gregochr.home.archfixtures.pact;

import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import org.junit.jupiter.api.Tag;

/**
 * Classes that use Pact's real provider annotations, outside every analysed package, for the test that shows the
 * pact-tag rule recognises them.
 */
public final class PactProviderFixtures {

    private PactProviderFixtures() {
    }

    /** Marked with {@code @Provider} and not tagged. */
    @Provider("fixture")
    public static class ProviderUntagged {
    }

    /** Has a {@code @PactVerifyProvider} method and is not tagged. */
    public static class VerifierUntagged {
        /** The marked method. */
        @PactVerifyProvider("fixture")
        public String message() {
            return "";
        }
    }

    /** Marked and tagged. */
    @Tag("pact")
    @Provider("fixture")
    public static class Tagged {
    }
}
