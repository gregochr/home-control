package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.api.HuePactFixtures.named;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import com.jayway.jsonpath.JsonPath;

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

import tools.jackson.databind.node.ObjectNode;

/**
 * Verifies the pacts that consumers outside this repository wrote for hue-service (STEP-9, 9h-pact), from the
 * committed {@code pacts/external} folder: today CineLight's {@code cinelight-hue-service.json}. Every interaction
 * is answered by the running service over MockMvc with the real filters, from a bridge the provider state arranges
 * through the service's own cache, and a command is run by the stub executor (which succeeds, or fails once as a
 * state asks).
 *
 * <p>The folder is {@code ${pact.rootDir}/external}: Maven sets {@code pact.rootDir} to the repository's
 * {@code pacts} folder, so the path does not depend on the module's working directory. The folder is read whole, so
 * a consumer's file that is lost leaves nothing to verify and fails here (Pact refuses a folder with no pacts), which
 * is why this class does not ignore a missing pact. CI's step that deletes {@code pacts/*.json} does not reach it.
 * An external file is refreshed by its owner: they regenerate it in their repository and copy it here
 * (docs/API.md, "External consumers").
 */
@Tag("pact")
@Provider("hue-service")
@PactFolder("${pact.rootDir}/external")
class HueExternalPactTest extends HueApiTestBase {

    private static final String BRIDGE_ANSWERS = "room lounge is on the bridge and the bridge answers commands";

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

    /**
     * The named fixture: room lounge with its scenes {@code lounge_scene_1} to {@code lounge_scene_7}, and the
     * states check that the keys the consumer's pact names are the ones the service derives.
     */
    @State("the bridge's catalogue is known")
    void catalogueKnown() throws Exception {
        service.cacheChanged(Fx.changed(named()));
        String body = mvc.perform(get("/v1/catalogue").header("X-Client-Id", "cinelight")).andReturn().getResponse()
            .getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$.scenes[?(@.group=='rooms/lounge')].key"))
            .contains("lounge_scene_1", "lounge_scene_2", "lounge_scene_3");
        assertThat(JsonPath.<List<Object>>read(body, "$.scenes[*].level")).doesNotContainNull();
    }

    @State("room lounge shows scene lounge_scene_1 and the bridge is online")
    void sceneShowing() {
        // The fixture shows scenes 301 and 302 at once, which names no active scene: only 301 stays active.
        service.cacheChanged(Fx.changed(named().andThen(data ->
            ((ObjectNode) Fx.find(data, 302).path("status")).put("active", "inactive"))));
    }

    @State(BRIDGE_ANSWERS)
    void bridgeAnswers() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("room lounge has a snapshot")
    void hasSnapshot() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("room lounge has no snapshot")
    void hasNoSnapshot() {
        service.cacheChanged(Fx.changed(named()));
        StubBeans.failNextRunWithNoSnapshot();
    }

    @State("the bridge is offline")
    void bridgeOffline() {
        service.cacheChanged(Fx.changed(named()));
        service.online(false);
    }
}
