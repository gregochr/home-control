package org.gregochr.home.sonos.api;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.config.ApiStubs;
import org.gregochr.home.sonos.config.SonosServiceApplication;
import org.gregochr.home.sonos.testing.DiscoveryIdle;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * The running service for the endpoint tests: the whole application on an in-memory {@link FakeSonos}, with two
 * rooms in one group, {@code room_1} coordinating. The queues and the executor are the real ones, so a command that
 * is accepted really runs, and a test waits for its calls on the fake.
 */
@Tag("spring")
@SpringBootTest(classes = SonosServiceApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ApiStubs.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
abstract class SonosApiTestBase {

    protected static final String PROBLEM = "urn:home-control:problem:";

    private static final AtomicLong READ_SEQ = new AtomicLong(1);

    /**
     * Matches a problem response: {@code application/problem+json} and the given problem type.
     *
     * @param slug the last segment of the problem type URN
     * @return the matcher
     */
    protected static ResultMatcher problem(String slug) {
        return result -> {
            MockMvcResultMatchers.header().string("Content-Type", "application/problem+json").match(result);
            MockMvcResultMatchers.jsonPath("$.type").value(PROBLEM + slug).match(result);
        };
    }

    /** The contexts whose first discovery attempt has been waited for: once each, since it ran at the start. */
    private static final Set<ApplicationContext> SETTLED = Collections.synchronizedSet(
        Collections.newSetFromMap(new IdentityHashMap<>()));

    @Autowired
    private ApplicationContext context;

    @Autowired
    private SonosLink link;

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected FakeSonos sonos;

    @Autowired
    protected StateStore store;

    @Autowired
    protected CommandQueues queues;

    @BeforeEach
    void theHouseholdIsUp() {
        if (SETTLED.add(context)) {
            DiscoveryIdle.await(link);
        }
        sonos.healAll();
        sonos.clearCalls();
        sonos.statusOf(1, true, false);
        sonos.statusOf(2, true, false);
        sonos.volumeOf(1, 20);
        sonos.volumeOf(2, 20);
        sonos.muteOf(1, false);
        sonos.muteOf(2, false);
        sonos.publish(Topologies.grouped(READ_SEQ.incrementAndGet(), 1, 2));
    }

    /**
     * Returns once an accepted command has succeeded. A test that leaves one running leaves it to the next test of
     * its class, where it can still write to a speaker or regroup the rooms.
     */
    protected void awaitSucceeded(MvcResult accepted) throws Exception {
        String id = JsonPath.read(accepted.getResponse().getContentAsString(), "$.commandId");
        Eventually.await("command " + id + " to succeed",
            () -> "succeeded".equals(PactArrangements.statusOf(mvc, id)));
    }

    protected static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
