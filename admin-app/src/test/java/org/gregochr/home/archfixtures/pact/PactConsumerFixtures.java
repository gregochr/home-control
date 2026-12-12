package org.gregochr.home.archfixtures.pact;

import au.com.dius.pact.consumer.junit5.PactTestFor;
import org.junit.jupiter.api.Tag;

/**
 * Classes that use Pact's real consumer annotation, outside every analysed package, for the test that shows the
 * pact-tag rule recognises it.
 */
public final class PactConsumerFixtures {

    private PactConsumerFixtures() {
    }

    /** Uses Pact and is not tagged. */
    @PactTestFor(providerName = "fixture")
    public static class Untagged {
    }

    /** Uses Pact and is tagged. */
    @Tag("pact")
    @PactTestFor(providerName = "fixture")
    public static class Tagged {
    }
}
