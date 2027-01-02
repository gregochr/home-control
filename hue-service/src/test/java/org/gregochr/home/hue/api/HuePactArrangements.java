package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Eventually;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The arrangements that the provider states of more than one Hue pact verification are made of. */
final class HuePactArrangements {

    private HuePactArrangements() {
    }

    /** The bridge's status as a service that has just started reports it, when nothing of it is known. */
    static String bridgeNotYetTried(EventCodec codec, StateStore store) throws InterruptedException {
        ReportsOnline fresh = atStart();
        ResourceState before = store.get(HueKinds.HOME);
        try {
            return codec.encode(EventProbe.firstMatching(store,
                () -> store.update(HueKinds.HOME, state -> state.withReported(fresh)),
                EventProbe.state("bridge/home", state -> fresh.equals(state.reported()))));
        } finally {
            store.update(HueKinds.HOME, state -> before);
        }
    }

    private static ReportsOnline atStart() {
        List<ReportsOnline> reported = new ArrayList<>();
        new CatalogueService(Pins.NONE, new DeviceReports() {
            @Override
            public void register(ResourceId resource) {
                // nothing is kept of it
            }

            @Override
            public void report(ResourceId resource, ReportsOnline state) {
                reported.add(state);
            }

            @Override
            public void occurrence(ResourceId resource, Object data) {
                // none at a start
            }
        }).start();
        return reported.getLast();
    }

    /** The message of a snapshot of the service's whole state. */
    static String snapshot(EventCodec codec, StateStore store) throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> { }, EventProbe.snapshot()));
    }

    /** A command of the client that has succeeded, and its id under the name the pacts ask for. */
    static Map<String, Object> succeededCommand(MockMvc mvc, String client, MockHttpServletRequestBuilder request)
            throws Exception {
        String id = accept(mvc, client, request);
        Eventually.await("the command to succeed", () -> statusOf(mvc, id).equals("succeeded"));
        return Map.of("commandId", id);
    }

    /** Sends a command of the client, which the service answers with 202, and returns the command's id. */
    static String accept(MockMvc mvc, String client, MockHttpServletRequestBuilder request) throws Exception {
        MvcResult accepted = mvc.perform(request.header("X-Client-Id", client)).andExpect(status().isAccepted())
            .andReturn();
        return JsonPath.read(accepted.getResponse().getContentAsString(), "$.commandId");
    }

    /** The status of a command, read from the service. */
    static String statusOf(MockMvc mvc, String id) {
        try {
            return JsonPath.read(mvc.perform(get("/v1/commands/" + id)).andReturn().getResponse()
                .getContentAsString(), "$.status");
        } catch (Exception e) {
            throw new IllegalStateException("The read of command " + id + " failed", e);
        }
    }
}
