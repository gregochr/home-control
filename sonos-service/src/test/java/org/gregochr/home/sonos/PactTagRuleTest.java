package org.gregochr.home.sonos;

import static org.assertj.core.api.Assertions.assertThat;

import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import org.gregochr.home.archfixtures.pact.PactProviderFixtures;
import org.gregochr.home.platform.core.testing.RuleBites;
import org.gregochr.home.platform.core.testing.TestRules;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The pact-tag rule matches Pact by name, so this ties the names it uses to the real provider annotations. */
@Tag("pact")
class PactTagRuleTest {

    @Test
    void theRuleNamesTheRealProviderAnnotations() {
        assertThat(TestRules.pactAnnotations()).contains(Provider.class.getName(), PactVerifyProvider.class.getName());
    }

    @Test
    void aClassMarkedWithTheRealProviderAnnotationAndNoTagIsRefused() {
        RuleBites.assertRejects(TestRules.pactTestsAreTagged(), "is not tagged @Tag(\"pact\")",
            PactProviderFixtures.ProviderUntagged.class, PactProviderFixtures.Tagged.class);
    }

    @Test
    void aClassWithTheRealVerifierMethodAndNoTagIsRefused() {
        RuleBites.assertRejects(TestRules.pactTestsAreTagged(), "is not tagged @Tag(\"pact\")",
            PactProviderFixtures.VerifierUntagged.class, PactProviderFixtures.Tagged.class);
    }
}
