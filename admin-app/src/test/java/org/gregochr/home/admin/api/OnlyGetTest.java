package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The app is read-only: every handler of ours answers GET (and HEAD, which Spring adds), nothing else, and a write
 * to any page is refused, with a 403 when it carries an Origin and a 405 when it does not.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class OnlyGetTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private MockMvc mvc;

    private List<RequestMappingInfo> ourHandlers() {
        return mappings.getHandlerMethods().entrySet().stream()
            .filter(entry -> entry.getValue().getBeanType().getName().startsWith("org.gregochr.home.admin."))
            .map(java.util.Map.Entry::getKey).toList();
    }

    private List<String> ourPaths() {
        List<String> paths = new ArrayList<>();
        for (RequestMappingInfo info : ourHandlers()) {
            paths.addAll(info.getPathPatternsCondition().getPatternValues());
        }
        return paths;
    }

    @Test
    void everyHandlerOfOursIsGetAndOnlyGet() {
        assertThat(ourHandlers()).isNotEmpty().allSatisfy(info -> assertThat(info.getMethodsCondition().getMethods())
            .containsExactly(RequestMethod.GET));
    }

    @Test
    void thePagesOfTheAppAreTheOnesTheStepNames() {
        assertThat(ourPaths()).containsExactlyInAnyOrder("/", "/catalogue", "/commands", "/discovery", "/music");
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE", "PATCH"})
    void aWriteWithAnOriginIsForbidden(String method) throws Exception {
        for (String path : ourPaths()) {
            int status = mvc.perform(request(HttpMethod.valueOf(method), path).header("Origin", "http://evil.example"))
                .andReturn().getResponse().getStatus();

            assertThat(status).as(method + " " + path).isEqualTo(403);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE", "PATCH"})
    void aWriteWithoutAnOriginIsNotAllowed(String method) throws Exception {
        for (String path : ourPaths()) {
            var response = mvc.perform(request(HttpMethod.valueOf(method), path)).andReturn().getResponse();

            assertThat(response.getStatus()).as(method + " " + path).isEqualTo(405);
            assertThat(Set.of(response.getHeader("Allow").split(",\\s*"))).contains("GET");
        }
    }
}
