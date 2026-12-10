package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.command.HueSpec;
import org.gregochr.home.hue.config.HueServiceApplication;
import org.gregochr.home.hue.config.StubBeans;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/** The running service for the endpoint tests: the whole app with a stub executor, the bridge online and cached. */
@Tag("spring")
@SpringBootTest(classes = HueServiceApplication.class, properties = {"hue.bridge-ip=127.0.0.1",
    "hue.bridge-id=0000000000000000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StubBeans.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
abstract class HueApiTestBase {

    protected static final String PROBLEM = "urn:home-control:problem:";

    private static final Path KEY = StubBeans.keyFile();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("hue.app-key-file", KEY::toString);
    }

    @MockitoBean
    private BridgeMonitor monitor;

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

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected CatalogueService service;

    @BeforeEach
    void bridgeIsUp() {
        StubBeans.RUN.clear();
        service.online(true);
        service.cacheChanged(Fx.view());
    }

    protected static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    protected static HueSpec lastRun() {
        assertThat(StubBeans.RUN).isNotEmpty();
        return StubBeans.RUN.get(StubBeans.RUN.size() - 1);
    }
}
