package org.gregochr.home.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.web.fixture.FakeLampExecutor;
import org.gregochr.home.platform.web.fixture.LampSpecs;
import org.gregochr.home.platform.web.openapi.ApiSummaries;
import org.gregochr.home.platform.web.openapi.PlatformOpenApi;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/** The OpenAPI metadata is wired where springdoc is on the classpath (a service's tests) and absent where it is not. */
@Tag("spring")
class OpenApiWiringTest {

    private final WebApplicationContextRunner service = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
            HomePlatformWebAutoConfiguration.class, HomePlatformServiceAutoConfiguration.class))
        .withBean(ServiceDescriptor.class, () -> new ServiceDescriptor(ResourceKey.of("lamp")))
        .withBean(FakeLampExecutor.class).withBean(FamilyProjection.class, LampSpecs.Projection::new);

    @Test
    void withSpringdocTheCustomiserIsAnInstalledBean() {
        service.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(PlatformOpenApi.class);
        });
    }

    @Test
    void withoutSpringdocTheContextStartsWithNoCustomiserAndSummariesStillWork() {
        service.withClassLoader(new FilteredClassLoader("org.springdoc", "io.swagger"))
            .withBean(ApiSummaries.class, () -> new ApiSummaries(Map.of("GET /x", "X")))
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean(PlatformOpenApi.class);
                assertThat(context.getBean(ApiSummaries.class).of("GET", "/x")).contains("X");
            });
    }
}
