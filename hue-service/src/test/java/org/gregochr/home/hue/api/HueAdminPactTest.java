package org.gregochr.home.hue.api;

import static org.gregochr.home.hue.api.HuePactFixtures.lounge;
import static org.gregochr.home.hue.api.HuePactFixtures.named;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.config.StubBeans;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Verifies the pact admin-app wrote for hue-service (STEP-8, 8a) from the committed {@code pacts/} folder: the two
 * reads it makes, answered by the running service over MockMvc with the real filters, from a bridge the provider
 * state arranges through the service's own cache.
 */
@Tag("pact")
@Provider("hue-service")
@au.com.dius.pact.provider.junitsupport.Consumer("admin-app")
@PactFolder("${pact.rootDir}")
class HueAdminPactTest extends HueApiTestBase {

    @Autowired
    private StateStore store;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        EventProbe.awaitNoneInFlight(store);
        context.setTarget(new Spring7MockMvcTestTarget(mvc));
    }

    @AfterEach
    void nothingIsLeftInFlight() {
        StubBeans.reset();
        EventProbe.awaitNoneInFlight(store);
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("room lounge is on and zone guest_room has gone")
    void loungeOnAndZoneGone() {
        service.cacheChanged(Fx.changed(named().andThen(lounge(true, 40.0))));
        service.cacheChanged(Fx.changed(named().andThen(lounge(true, 40.0)).andThen(Fx.remove(11))));
    }

    @State("the bridge's catalogue is known")
    void catalogueKnown() {
        service.cacheChanged(Fx.changed(named()));
    }
}
