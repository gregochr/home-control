package org.gregochr.home.admin;

import static org.assertj.core.api.Assertions.assertThat;

import au.com.dius.pact.consumer.junit5.PactTestFor;
import org.gregochr.home.archfixtures.pact.PactConsumerFixtures;
import org.gregochr.home.platform.core.testing.RuleBites;
import org.gregochr.home.platform.core.testing.TestRules;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The pact-tag rule matches Pact by name, so this ties the name it uses to the real consumer annotation. */
@Tag("pact")
class PactTagRuleTest {

    @Test
    void theRuleNamesTheRealConsumerAnnotation() {
        assertThat(TestRules.pactAnnotations()).contains(PactTestFor.class.getName());
    }

    @Test
    void aClassWithTheRealConsumerAnnotationAndNoTagIsRefused() {
        RuleBites.assertRejects(TestRules.pactTestsAreTagged(), "is not tagged @Tag(\"pact\")",
            PactConsumerFixtures.Untagged.class, PactConsumerFixtures.Tagged.class);
    }
}
