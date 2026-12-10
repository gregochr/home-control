package org.gregochr.home.sonos;

import static com.tngtech.archunit.base.DescribedPredicate.and;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.XMLStreamWriter;
import javax.xml.transform.TransformerFactory;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.sonos.upnp.DidlWriter;
import org.gregochr.home.sonos.upnp.SecureXml;
import org.gregochr.home.sonos.upnp.SoapEnvelopeWriter;

/**
 * Layering rules for sonos-service (STEP-4, "Module layout"). The direction between packages is in
 * {@code SonosLayersArchitectureTest}.
 */
@AnalyzeClasses(packages = "org.gregochr.home.sonos", importOptions = ImportOption.DoNotIncludeTests.class)
class SonosArchitectureTest {

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.sonos.api..", "org.gregochr.home.sonos.config..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "org.springframework.boot..");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.sonos.api..", "org.gregochr.home.sonos.config..")
        .should().dependOnClassesThat().resideInAPackage("org.gregochr.home.platform.web..");

    @ArchTest
    static final ArchRule THE_SEAM_USES_ONLY_THE_JDK_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.device..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.device..", "java..",
            "org.gregochr.home.platform.core..");

    @ArchTest
    static final ArchRule THE_UPNP_CLIENT_USES_ONLY_THE_SEAM_THE_JDK_XML_SLF4J_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.upnp")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.upnp",
            "org.gregochr.home.sonos.device..", "java..", "javax..", "org.slf4j..",
            "org.gregochr.home.platform.core..");

    @ArchTest
    static final ArchRule THE_LINK_PACKAGE_ADDS_ONLY_ITSELF_AND_THE_JDK_HTTP_SERVER = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.upnp.link..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.upnp",
            "org.gregochr.home.sonos.upnp.link..", "org.gregochr.home.sonos.device..", "java..", "javax..",
            "org.slf4j..", "org.gregochr.home.platform.core..", "com.sun.net.httpserver..");

    @ArchTest
    static final ArchRule ONLY_THE_COMMAND_PACKAGE_AND_CONFIG_USE_THE_HOUSEHOLD_LOCKS = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.sonos.command..", "org.gregochr.home.sonos.config..")
        .should().dependOnClassesThat().haveSimpleName("HouseholdLocks")
        .because("the lock order is kept in one place, and only the executor and its wiring take locks");

    @ArchTest
    static final ArchRule ONLY_THE_ROOM_STATES_AND_THE_WIRING_USE_DEVICE_REPORTS = noClasses()
        .that().resideOutsideOfPackage("org.gregochr.home.sonos.config..")
        .and().doNotHaveFullyQualifiedName(RoomStates.class.getName())
        .should().dependOnClassesThat().haveFullyQualifiedName(DeviceReports.class.getName())
        .because("only the assembler reports what the device layer learns, so one lock can order every publication");

    @ArchTest
    static final ArchRule ONLY_CONFIG_API_AND_COMMAND_USE_THE_COMMAND_QUEUES = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.sonos.config..", "org.gregochr.home.sonos.api..",
            "org.gregochr.home.sonos.command..")
        .should().dependOnClassesThat().haveFullyQualifiedName(CommandQueues.class.getName())
        .because("device state reaches the queues only through DeviceReports, under the service's publication lock");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_THE_STATE_STORE = noClasses()
        .that().resideOutsideOfPackages("org.gregochr.home.sonos.config..", "org.gregochr.home.sonos.api..")
        .should().dependOnClassesThat().haveFullyQualifiedName(StateStore.class.getName())
        .because("what a device reports reaches the store only through DeviceReports; only endpoints read it");

    @ArchTest
    static final ArchRule NO_SERVICE_DEPENDS_ON_ANOTHER = noClasses()
        .should().dependOnClassesThat().resideInAnyPackage("org.gregochr.home.hue..", "org.gregochr.home.deck..");

    @ArchTest
    static final ArchRule XML_FACTORIES_ARE_NEVER_LOOKED_UP = noClasses()
        .should().callMethodWhere(and(
            target(nameMatching("newInstance|newFactory")),
            target(owner(assignableTo(XMLInputFactory.class).or(assignableTo(XMLOutputFactory.class))))))
        .because("only the default factories may be used, so no lookup by property, service or class loader; "
            + "this matches by name, so every overload is caught");

    @ArchTest
    static final ArchRule NO_OTHER_XML_API_IS_USED = noClasses()
        .should().dependOnClassesThat().areAssignableTo(DocumentBuilderFactory.class)
        .orShould().dependOnClassesThat().areAssignableTo(SAXParserFactory.class)
        .orShould().dependOnClassesThat().areAssignableTo(TransformerFactory.class)
        .because("DOM, SAX and XSLT factories are not used here");

    @ArchTest
    static final ArchRule ONLY_SECURE_XML_READS_XML = noClasses()
        .that(areNot(SecureXml.class))
        .should().dependOnClassesThat(equivalentTo(XMLInputFactory.class).or(equivalentTo(XMLStreamReader.class))
            .or(equivalentTo(XMLEventReader.class)))
        .because("every document is read through SecureXml, which configures the factory in one place");

    @ArchTest
    static final ArchRule ONLY_THE_TWO_WRITERS_WRITE_XML = noClasses()
        .that(areNot(SoapEnvelopeWriter.class).and(areNot(DidlWriter.class)))
        .should().dependOnClassesThat(equivalentTo(XMLOutputFactory.class).or(equivalentTo(XMLStreamWriter.class)))
        .because("XML is written only by the envelope and DIDL writers, which escape every value once");

    private static DescribedPredicate<JavaClass> areNot(Class<?> type) {
        return DescribedPredicate.describe("are not " + type.getSimpleName() + " or its nested classes",
            javaClass -> !javaClass.getName().equals(type.getName())
                && !javaClass.getName().startsWith(type.getName() + "$"));
    }

    @ArchTest
    static final ArchRule NO_STANDARD_STREAMS = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

    @ArchTest
    static final ArchRule NO_GENERIC_EXCEPTIONS = NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;

    @ArchTest
    static final ArchRule NO_JAVA_UTIL_LOGGING = NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

    @ArchTest
    static final ArchRule NO_FIELD_INJECTION = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
}
