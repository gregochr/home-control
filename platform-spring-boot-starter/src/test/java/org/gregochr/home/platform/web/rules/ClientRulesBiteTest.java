package org.gregochr.home.platform.web.rules;

import org.gregochr.home.archfixtures.web.client.FilterUser;
import org.gregochr.home.archfixtures.web.client.PlumbingCodec;
import org.gregochr.home.archfixtures.web.client.PlumbingCommand;
import org.gregochr.home.archfixtures.web.client.PlumbingState;
import org.gregochr.home.archfixtures.web.client.ServletUser;
import org.gregochr.home.archfixtures.web.client.SpiUser;
import org.gregochr.home.archfixtures.web.client.TextUser;
import org.gregochr.home.platform.core.testing.ClientRules;
import org.gregochr.home.platform.core.testing.RuleBites;
import org.junit.jupiter.api.Test;

/**
 * {@link ClientRules#onlyThePlatformsPublicParts} fails for a client that reaches into the device-service plumbing of
 * platform-core or the starter's internals, and passes for one that uses only the public parts. It lives in the
 * starter because a fixture needs the starter on its classpath.
 */
class ClientRulesBiteTest {

    private static final String BASE = "org.gregochr.home.archfixtures.web.client";

    @Test
    void theDeviceStateStoreIsRefused() {
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE),
            "has type <org.gregochr.home.platform.core.state.StateStore>", PlumbingState.class, TextUser.class);
    }

    @Test
    void theDeviceCodecIsRefused() {
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE),
            "has type <org.gregochr.home.platform.core.codec.EventCodec>", PlumbingCodec.class, TextUser.class);
    }

    @Test
    void theDeviceCommandPlumbingIsRefused() {
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE),
            "has type <org.gregochr.home.platform.core.command.CommandId>", PlumbingCommand.class, TextUser.class);
    }

    @Test
    void theStartersInternalsAreRefused() {
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE),
            "has type <org.gregochr.home.platform.web.filter.ClientIdFilter>", FilterUser.class, TextUser.class);
    }

    @Test
    void thePlatformsTextAndKeyAndTheStartersSpiAndWiringAreAllowed() {
        RuleBites.assertAccepts(ClientRules.onlyThePlatformsPublicParts(BASE), TextUser.class, SpiUser.class);
    }

    @Test
    void theServletApiIsRefusedUnlessTheClientNamesItAsAnExtra() {
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE),
            "has type <jakarta.servlet.http.HttpServletRequest>", ServletUser.class, TextUser.class);
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE, "com.samskivert.mustache.."),
            "has type <jakarta.servlet.http.HttpServletRequest>", ServletUser.class, TextUser.class);
    }

    @Test
    void theOverloadAcceptsAClassThatUsesTheExtraPackage() {
        RuleBites.assertAccepts(ClientRules.onlyThePlatformsPublicParts(BASE, "com.samskivert.mustache..",
            "jakarta.servlet.."), ServletUser.class, TextUser.class);
    }

    @Test
    void theOverloadStillRefusesTheDevicePlumbingAndTheStartersInternals() {
        String[] extras = {"com.samskivert.mustache..", "jakarta.servlet.."};

        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE, extras),
            "has type <org.gregochr.home.platform.core.state.StateStore>", PlumbingState.class, ServletUser.class);
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE, extras),
            "has type <org.gregochr.home.platform.core.codec.EventCodec>", PlumbingCodec.class, ServletUser.class);
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE, extras),
            "has type <org.gregochr.home.platform.core.command.CommandId>", PlumbingCommand.class,
            ServletUser.class);
        RuleBites.assertRejects(ClientRules.onlyThePlatformsPublicParts(BASE, extras),
            "has type <org.gregochr.home.platform.web.filter.ClientIdFilter>", FilterUser.class, ServletUser.class);
    }
}
