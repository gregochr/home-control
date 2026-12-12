package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.Filter;

import org.apache.catalina.Container;
import org.apache.catalina.core.StandardContext;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;

/**
 * The filter chain a running service really has, read from the server and not from the registrations: Boot's
 * encoding filter, Boot's observation filter, and then the starter's four (Origin and Host, client id, body limit,
 * empty body), in that order, ahead of Boot's own form-content and request-context filters and Tomcat's.
 */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FilterChainTest {

    @Autowired
    private ServletWebServerApplicationContext context;

    private List<Class<?>> chain() {
        TomcatWebServer server = (TomcatWebServer) context.getWebServer();
        List<Class<?>> filters = new ArrayList<>();
        for (Container child : server.getTomcat().getHost().findChildren()) {
            StandardContext standard = (StandardContext) child;
            for (FilterMap map : standard.findFilterMaps()) {
                Filter filter = standard.findFilterDef(map.getFilterName()).getFilter();
                filters.add(filter.getClass());
            }
        }
        return filters;
    }

    @Test
    void theChainIsEncodingObservationThenTheFourInTheirOrder() {
        List<String> names = chain().stream().map(Class::getSimpleName).toList();

        assertThat(names).containsExactly("OrderedCharacterEncodingFilter", "ServerHttpObservationFilter",
            "OriginRejectingFilter", "ClientIdFilter", "BodyLimitFilter", "EmptyBodyFilter",
            "OrderedFormContentFilter", "OrderedRequestContextFilter", "WsFilter");
    }
}
