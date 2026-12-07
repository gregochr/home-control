package org.gregochr.home.sonos;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.transform.TransformerFactory;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Layering rules for sonos-service (STEP-4, "Module layout"). Rules about packages that do not exist yet (they
 * arrive in steps 4b to 4d) are empty for now and bite as soon as the packages do.
 */
@AnalyzeClasses(packages = "org.gregochr.home.sonos", importOptions = ImportOption.DoNotIncludeTests.class)
class SonosArchitectureTest {

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.sonos.api..", "org.gregochr.home.sonos.config..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "org.springframework.boot..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.sonos.api..", "org.gregochr.home.sonos.config..")
        .should().dependOnClassesThat().resideInAPackage("org.gregochr.home.platform.web..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule THE_SEAM_USES_ONLY_THE_JDK_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.device..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.device..", "java..",
            "org.gregochr.home.platform.core..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule THE_UPNP_CLIENT_USES_ONLY_THE_SEAM_THE_JDK_XML_SLF4J_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.upnp")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.upnp",
            "org.gregochr.home.sonos.device..", "java..", "javax..", "org.slf4j..",
            "org.gregochr.home.platform.core..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule THE_LINK_PACKAGE_ADDS_ONLY_ITSELF_AND_THE_JDK_HTTP_SERVER = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.upnp.link..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.upnp",
            "org.gregochr.home.sonos.upnp.link..", "org.gregochr.home.sonos.device..", "java..", "javax..",
            "org.slf4j..", "org.gregochr.home.platform.core..", "com.sun.net.httpserver..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule ROOM_AND_COMMAND_NEVER_SEE_THE_UPNP_CLIENT = noClasses()
        .that().resideInAnyPackage("org.gregochr.home.sonos.room..", "org.gregochr.home.sonos.command..")
        .should().dependOnClassesThat().resideInAPackage("org.gregochr.home.sonos.upnp..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule THE_CLIENT_AND_ROOM_NEVER_SEE_THE_COMMAND_PACKAGE = noClasses()
        .that().resideInAnyPackage("org.gregochr.home.sonos.upnp..", "org.gregochr.home.sonos.room..")
        .should().dependOnClassesThat().resideInAPackage("org.gregochr.home.sonos.command..")
        .because("device locks live in the command package and never in link or state code")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule NO_SERVICE_DEPENDS_ON_ANOTHER = noClasses()
        .should().dependOnClassesThat().resideInAnyPackage("org.gregochr.home.hue..", "org.gregochr.home.deck..")
        .allowEmptyShould(true);

    @ArchTest
    static final ArchRule XML_IS_ONLY_PARSED_THROUGH_THE_DEFAULT_FACTORIES = noClasses()
        .should().callMethod(XMLInputFactory.class, "newInstance")
        .orShould().callMethod(XMLInputFactory.class, "newFactory")
        .orShould().callMethod(XMLOutputFactory.class, "newInstance")
        .orShould().callMethod(XMLOutputFactory.class, "newFactory")
        .orShould().dependOnClassesThat().areAssignableTo(DocumentBuilderFactory.class)
        .orShould().dependOnClassesThat().areAssignableTo(SAXParserFactory.class)
        .orShould().dependOnClassesThat().areAssignableTo(TransformerFactory.class)
        .because("only the default StAX factories, configured in SecureXml, may read or write XML");

    @ArchTest
    static final ArchRule NO_STANDARD_STREAMS = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

    @ArchTest
    static final ArchRule NO_GENERIC_EXCEPTIONS = NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;

    @ArchTest
    static final ArchRule NO_JAVA_UTIL_LOGGING = NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

    @ArchTest
    static final ArchRule NO_FIELD_INJECTION = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
}
