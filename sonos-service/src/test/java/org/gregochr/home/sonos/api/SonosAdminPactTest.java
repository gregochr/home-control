package org.gregochr.home.sonos.api;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Verifies the pact admin-app wrote for sonos-service (STEP-8, 8a) from the committed {@code pacts/} folder: the two
 * reads it makes, answered by the running service over MockMvc with the real filters, from a household the provider
 * state arranges through the in-memory speakers.
 */
@Tag("pact")
@Provider("sonos-service")
@au.com.dius.pact.provider.junitsupport.Consumer("admin-app")
@PactFolder("${pact.rootDir}")
class SonosAdminPactTest extends SonosApiTestBase {

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        sonos.clearFailures();
        EventProbe.awaitNoneInFlight(store);
        context.setTarget(new Spring7MockMvcTestTarget(mvc));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("room lounge plays in a group with bed1, room guest_room sleeps and room study has gone")
    void roomsInTheirStates() {
        PactHousehold.publishGroupOf(sonos, store, 2, "Lounge", "Bed1", "Guest Room", "Study");
        sonos.report(1, PactHousehold.playing());
        PactHousehold.publishWithASleeper(sonos, store, "guest_room", "Lounge", "Bed1");
        Eventually.await("the study to be gone", () -> store.snapshot().get("rooms/study") != null
            && PactHousehold.gone().test(store.snapshot().get("rooms/study")));
    }

    @State("the household's catalogue is known")
    void catalogueKnown() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
    }
}
