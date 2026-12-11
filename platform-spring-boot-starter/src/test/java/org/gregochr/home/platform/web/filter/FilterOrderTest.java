package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.List;

import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;

/**
 * The four filters' places: the Origin and Host gate, the client id, the body limit and the empty body, in that
 * order, starting two places after the highest precedence. The first is a client application's own (admin-app's
 * security headers, so that they are already on the Origin filter's 403) and the second is Boot's observation filter.
 * The whole chain of a running server is pinned by {@link FilterChainTest}.
 */
@Tag("spring")
class FilterOrderTest {

    private final WebApplicationContextRunner web = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
            HomePlatformWebAutoConfiguration.class));

    @Test
    void theFourFiltersTakeTheThirdToTheSixthPlace() {
        web.run(context -> {
            assertThat(context).hasNotFailed();
            List<FilterRegistrationBean<?>> registrations = context
                .getBeansOfType(FilterRegistrationBean.class).values().stream()
                .<FilterRegistrationBean<?>>map(registration -> (FilterRegistrationBean<?>) registration)
                .sorted(Comparator.comparingInt(FilterRegistrationBean::getOrder)).toList();

            List<Class<?>> filters = registrations.stream().<Class<?>>map(
                registration -> registration.getFilter().getClass()).toList();
            assertThat(filters).containsExactly(OriginRejectingFilter.class, ClientIdFilter.class,
                BodyLimitFilter.class, EmptyBodyFilter.class);
            assertThat(registrations).extracting(FilterRegistrationBean::getOrder).containsExactly(
                Ordered.HIGHEST_PRECEDENCE + 2, Ordered.HIGHEST_PRECEDENCE + 3, Ordered.HIGHEST_PRECEDENCE + 4,
                Ordered.HIGHEST_PRECEDENCE + 5);
        });
    }
}
