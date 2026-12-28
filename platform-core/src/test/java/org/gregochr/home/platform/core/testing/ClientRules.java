package org.gregochr.home.platform.core.testing;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchRule;

/**
 * The architecture rules every client of the device services shares (docs/PLAN.md section 8, H4). A client talks to
 * the services over HTTP, so a later one (Apple Home, say) states its rule in one line with this.
 */
public final class ClientRules {

    private static final String PLATFORM_CORE = "org.gregochr.home.platform.core..";
    private static final String PLATFORM_CLIENT = "org.gregochr.home.platform.client..";
    private static final String STARTER_SPI = "org.gregochr.home.platform.web.spi..";
    private static final String STARTER_BIND = "org.gregochr.home.platform.web.bind..";
    private static final String[] DEVICE_SERVICE_PLUMBING = {"org.gregochr.home.platform.core.state..",
        "org.gregochr.home.platform.core.codec..", "org.gregochr.home.platform.core.command.."};
    private static final String STARTER_WEB_WIRING = "org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration";

    private ClientRules() {
    }

    /**
     * A client may depend on its own packages, the JDK, SLF4J, Jackson, Spring, platform-core, platform-client,
     * and of the starter only the {@code spi} types, the opt-in {@code bind} listeners and the web
     * auto-configuration it imports. It may not depend on a device service's code, nor on the rest of the starter
     * (controllers, filters, sessions, the service auto-configuration, properties and scheduler), which belongs to
     * the services, nor on the device-service plumbing of platform-core ({@code state}, {@code codec} and
     * {@code command}): a client reads the wire shape itself and owns no device state or commands.
     *
     * @param base the client's root package, for example {@code org.gregochr.home.deck}
     * @return the rule
     */
    public static ArchRule onlyThePlatformsPublicParts(String base) {
        return onlyThePlatformsPublicParts(base, new String[0]);
    }

    /**
     * The same rule for a client that also uses a library beyond the shared set, such as admin-app's template engine
     * and the servlet API. The extra packages are allowed and nothing else changes: the device-service plumbing of
     * platform-core and the starter's internals stay refused.
     *
     * @param base the client's root package
     * @param extraAllowedPackages package patterns the client may also use, such as {@code com.samskivert.mustache..}
     * @return the rule
     */
    public static ArchRule onlyThePlatformsPublicParts(String base, String... extraAllowedPackages) {
        DescribedPredicate<JavaClass> allowed = resideInAnyPackage(base + "..", "java..", "org.slf4j..",
            "tools.jackson..", "com.fasterxml.jackson.annotation..", "org.springframework..", PLATFORM_CORE,
            PLATFORM_CLIENT, STARTER_SPI, STARTER_BIND).or(name(STARTER_WEB_WIRING))
            .or(resideInAnyPackage(extraAllowedPackages));
        return classes()
            .that().resideInAPackage(base + "..")
            .should().onlyDependOnClassesThat(allowed.and(DescribedPredicate.not(
                resideInAnyPackage(DEVICE_SERVICE_PLUMBING))))
            .because("a client depends on platform-core (but not its state, codec and command plumbing), "
                + "platform-client and the starter's public wiring (the spi types, the bind listeners and "
                + "HomePlatformWebAutoConfiguration), "
                + "never on a device service or the starter's internals");
    }
}
