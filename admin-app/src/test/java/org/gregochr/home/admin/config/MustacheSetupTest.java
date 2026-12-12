package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.samskivert.mustache.Mustache;
import com.samskivert.mustache.MustacheException;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.mustache.servlet.view.MustacheViewResolver;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.View;

/**
 * The first test of the module, and the stop rule of STEP-8: Boot's Mustache support takes the app's own compiler, and
 * that compiler makes a misspelled name an error, never an empty space. If this cannot pass, the plan falls back to
 * Thymeleaf, which goes to the owner first.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest
@Import(StubSourceConfig.class)
class MustacheSetupTest {

    @Autowired
    private ConfigurableApplicationContext context;

    @Autowired
    private Mustache.Compiler compiler;

    @Autowired
    private MustacheViewResolver resolver;

    private String render(String template, Map<String, Object> model, MockHttpServletRequest request)
            throws Exception {
        View view = resolver.resolveViewName(template, Locale.ROOT);
        assertThat(view).as(template).isNotNull();
        MockHttpServletResponse response = new MockHttpServletResponse();
        view.render(model, request, response);
        return response.getContentAsString();
    }

    private String render(String template, Map<String, Object> model) throws Exception {
        return render(template, model, new MockHttpServletRequest());
    }

    private static List<Throwable> chain(Throwable failure) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            chain.add(cause);
        }
        return chain;
    }

    private void assertRenderFails(String template, Map<String, Object> model, MockHttpServletRequest request) {
        assertThatThrownBy(() -> render(template, model, request)).satisfies(failure -> assertThat(chain(failure))
            .as("a MustacheException somewhere in the cause chain of %s", template)
            .anyMatch(MustacheException.class::isInstance));
    }

    @Test
    void theViewResolverUsesTheAppsOwnCompilerAndThereIsOnlyOne() {
        assertThat(context.getBeansOfType(Mustache.Compiler.class)).containsOnlyKeys("mustacheCompiler");
        assertThat(ReflectionTestUtils.getField(resolver, "compiler")).isSameAs(compiler);
    }

    @Test
    void theCompilerIsTheOneAdminBeansDefines() {
        assertThat(context.getBeanFactory().getBeanDefinition("mustacheCompiler").getFactoryBeanName())
            .isEqualTo("adminBeans");
    }

    @Test
    void aVariableThatIsThereIsPrintedAndEscaped() throws Exception {
        assertThat(render("t-escape", Map.of("text", "<b>&\"'"))).isEqualTo("<p>&lt;b&gt;&amp;&quot;&#39;</p>\n");
    }

    @Test
    void aMisspelledVariableFailsRendering() {
        assertRenderFails("t-misspelled-variable", Map.of("name", "x"), new MockHttpServletRequest());
    }

    @Test
    void aMisspelledSectionFailsRendering() {
        assertRenderFails("t-misspelled-section", Map.of("items", List.of("a")), new MockHttpServletRequest());
    }

    @Test
    void aMisspelledPropertyOfAnItemFailsRendering() {
        assertRenderFails("t-misspelled-property", Map.of("person", Map.of("name", "n")),
            new MockHttpServletRequest());
    }

    @Test
    void aSpringPropertyCannotBeReadFromATemplate() {
        assertThat(context.getEnvironment().getProperty("server.port")).isNotNull();

        assertRenderFails("t-spring-property", Map.of(), new MockHttpServletRequest());
    }

    @Test
    void aRequestAttributeIsNotExposed() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("requestOnly", "from the request");

        assertRenderFails("t-request-attribute", Map.of(), request);
    }

    @Test
    void aSessionAttributeIsNotExposed() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute("sessionOnly", "from the session");

        assertRenderFails("t-session-attribute", Map.of(), request);
    }

    @Test
    void theSpringMacroHelpersAreNotExposed() {
        assertRenderFails("t-macro-helpers", Map.of(), new MockHttpServletRequest());
    }

    @Test
    void aRequestAttributeCannotOverrideTheModel() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("title", "from the request");

        assertThat(render("t-override", Map.of("title", "from the model"), request)).isEqualTo("from the model\n");
    }

    @Test
    void theResolverHasTheDocumentedLocationAndTheOptionsAreOff() {
        assertThat(ReflectionTestUtils.getField(resolver, "prefix")).isEqualTo("classpath:/templates/");
        assertThat(ReflectionTestUtils.getField(resolver, "suffix")).isEqualTo(".mustache");
        assertThat(ReflectionTestUtils.getField(resolver, "exposeRequestAttributes")).isEqualTo(false);
        assertThat(ReflectionTestUtils.getField(resolver, "exposeSessionAttributes")).isEqualTo(false);
        assertThat(ReflectionTestUtils.getField(resolver, "allowRequestOverride")).isEqualTo(false);
        assertThat(ReflectionTestUtils.getField(resolver, "allowSessionOverride")).isEqualTo(false);
        assertThat(ReflectionTestUtils.getField(resolver, "exposeSpringMacroHelpers")).isEqualTo(false);
    }

    @Test
    void aTemplateThatDoesNotExistIsNotAView() throws Exception {
        assertThat(resolver.resolveViewName("no-such-template", Locale.ROOT)).isNull();
    }
}
