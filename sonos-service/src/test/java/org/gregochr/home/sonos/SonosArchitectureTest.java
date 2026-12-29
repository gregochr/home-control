package org.gregochr.home.sonos;

import static com.tngtech.archunit.base.DescribedPredicate.and;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noCodeUnits;

import java.util.Set;
import java.util.stream.Stream;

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
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.testing.ServiceRules;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.upnp.DidlWriter;
import org.gregochr.home.sonos.upnp.SecureXml;
import org.gregochr.home.sonos.upnp.SoapEnvelopeWriter;

/**
 * Layering rules for sonos-service (STEP-4, "Module layout"). The direction between packages is in
 * {@code SonosLayersArchitectureTest}.
 */
@AnalyzeClasses(packages = "org.gregochr.home.sonos", importOptions = ImportOption.DoNotIncludeTests.class)
class SonosArchitectureTest {

    private static final String BASE = "org.gregochr.home.sonos";

    /** Whether music comes back is decided in one pure function (docs/STEP-11.md 3.5). */
    private static final String PURE = ".*\\.command\\."
        + "(Restore|RoomFacts|RoomEvent|RoomChange|RoomSight|RoomDebts|Wish|News|Memory|Told|Mark)(\\$.*)?";

    @ArchTest
    static final ArchRule THE_DECISION_TO_RESTORE_IS_PURE = classes()
        .that().haveNameMatching(PURE)
        .should().onlyDependOnClassesThat(DescribedPredicate.describe("their own records and plain values",
            (JavaClass type) -> type.getName().matches(PURE)
                || type.getName().matches("java\\.(lang|util)\\.(?!System$|Thread$)[A-Za-z]+(\\$.*)?")
                || type.getName().matches("java\\.lang\\.(invoke|runtime)\\..*")
                || type.getName().equals("java.time.Duration") || type.isPrimitive() || type.isArray()));

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_SPRING = ServiceRules.springOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_TOUCH_THE_STARTERS_WEB_PACKAGE =
        ServiceRules.starterWebOnlyIn(BASE, "api", "config");

    @ArchTest
    static final ArchRule THE_SEAM_USES_ONLY_THE_JDK_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.device..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.device..", "java..",
            "org.gregochr.home.platform.core..");

    @ArchTest
    static final ArchRule THE_UPNP_CLIENT_USES_ONLY_THE_SEAM_THE_JDK_XML_SLF4J_AND_PLATFORM_CORE = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.upnp")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.upnp",
            "org.gregochr.home.sonos.device..", "org.gregochr.home.sonos.relay..", "java..", "javax..",
            "org.slf4j..", "org.gregochr.home.platform.core..");

    @ArchTest
    static final ArchRule THE_LINK_PACKAGE_ADDS_ONLY_ITSELF_AND_THE_JDK_HTTP_SERVER = classes()
        .that().resideInAPackage("org.gregochr.home.sonos.upnp.link..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("org.gregochr.home.sonos.upnp",
            "org.gregochr.home.sonos.upnp.link..", "org.gregochr.home.sonos.device..", "java..", "javax..",
            "org.slf4j..", "org.gregochr.home.platform.core..", "com.sun.net.httpserver..");

    @ArchTest
    static final ArchRule ONLY_THE_COMMAND_PACKAGE_AND_CONFIG_USE_THE_HOUSEHOLD_LOCKS = ServiceRules.onlyTheseDependOn(
        HouseholdLocks.class, BASE, Set.of(), Set.of("command", "config"),
        "the lock order is kept in one place, and only the executor and its wiring take locks");

    @ArchTest
    static final ArchRule ONLY_THE_ROOM_STATES_AND_THE_WIRING_USE_DEVICE_REPORTS =
        ServiceRules.deviceReportsOnlyIn(BASE, RoomStates.class);

    @ArchTest
    static final ArchRule ONLY_CONFIG_API_AND_SONOS_COMMANDS_USE_THE_COMMAND_QUEUES =
        ServiceRules.commandQueuesOnlyIn(BASE, SonosCommands.class);

    @ArchTest
    static final ArchRule ONLY_CONFIG_USES_THE_RAMP_RUNNER = ServiceRules.rampRunnerOnlyIn(BASE);

    @ArchTest
    static final ArchRule NO_SERVICE_CLASS_CONSTRUCTS_THE_RAMP_RUNNER =
        ServiceRules.noServiceClassConstructsTheRampRunner(BASE);

    @ArchTest
    static final ArchRule ONLY_CONFIG_SUPPLIES_THE_RAMP_PACER = ServiceRules.rampPolicyBeansOnlyIn(BASE);

    @ArchTest
    static final ArchRule ONLY_CONFIG_SUPPLIES_THE_RAMP_WATCH = ServiceRules.rampWatchBeanOnlyIn(BASE);

    @ArchTest
    static final ArchRule ONLY_API_AND_CONFIG_USE_THE_STATE_STORE = ServiceRules.stateStoreOnlyIn(BASE);

    @ArchTest
    static final ArchRule NO_SERVICE_DEPENDS_ON_ANOTHER = ServiceRules.noSiblingServices(BASE);

    /**
     * Calls aimed at a group's coordinator, and the volume write of a group member, are made in two places, each of
     * which re-reads the room's group after its last lock wait and immediately before the send (a regroup is published
     * without any lock, so a group read before a wait can be stale). VolumeRunner is the exception for setVolume only:
     * a set-volume or step command writes its own room's player, under that room's W, and the room it names is the
     * room it writes whichever group it is in, so a regroup cannot send it to the wrong place.
     */
    private static final String COMMAND = BASE + ".command";
    private static final String[] TRANSPORT_LAYER = {BASE + ".device..", BASE + ".upnp.."};
    private static final String CALLS_ON_A_COORDINATOR =
        "play|pause|next|previous|transportInfo|playFavourite|playStream|playItem|load|clear";

    @ArchTest
    static final ArchRule ONLY_COORDINATOR_HOLD_CALLS_A_COORDINATOR = noClasses()
        .that(resideInAPackage(BASE + "..").and(not(resideInAnyPackage(TRANSPORT_LAYER)))
            .and(areNotNamed(COMMAND + ".CoordinatorHold")))
        .should().callMethodWhere(and(
            target(nameMatching(CALLS_ON_A_COORDINATOR)),
            target(owner(assignableTo(org.gregochr.home.sonos.device.SonosTransport.class)))))
        .because("a coordinator call is made by CoordinatorHold, which re-reads the room's group after the last lock "
            + "wait and just before the send; every class in the service is held to it except the transport's own "
            + "implementation layer (the device seam and the UPnP client with its link, which implement and wrap "
            + "SonosTransport and make its calls)");

    @ArchTest
    static final ArchRule ONLY_MEMBER_WRITE_AND_VOLUME_RUNNER_WRITE_A_VOLUME = noClasses()
        .that(resideInAPackage(BASE + "..").and(not(resideInAnyPackage(TRANSPORT_LAYER)))
            .and(areNotNamed(COMMAND + ".MemberWrite")).and(areNotNamed(COMMAND + ".VolumeRunner")))
        .should().callMethodWhere(and(
            target(nameMatching("setVolume")),
            target(owner(assignableTo(org.gregochr.home.sonos.device.SonosTransport.class)))))
        .because("a member's volume is written by MemberWrite, which checks the group under the member's W; "
            + "VolumeRunner writes only its own room's player; every class in the service is held to it except the "
            + "transport's own implementation layer (the device seam and the UPnP client with its link)");

    /**
     * The final checks of a write or a pause wait for nothing: every check is read from something found before the
     * checks (see {@code ResourceReads}), because a ledger or queues call that looks a queue up takes the registry's
     * monitor and so can block after the checks before it passed.
     */
    private static final String LOOKS_A_QUEUE_UP = "the ledger and the queues look a queue up under a monitor";

    @ArchTest
    static final ArchRule THE_FINAL_CHECKS_OF_A_MEMBER_WRITE_DO_NOT_CALL_THE_LEDGER = noCodeUnits()
        .that().haveNameMatching("stale|gone|lambda\\$(stale|gone)\\$\\d+")
        .and().areDeclaredInClassesThat(areNamedOrNested(COMMAND + ".MemberWrite")
            .or(areNamedOrNested(COMMAND + ".RampMember")))
        .should(callTheLedgerOrTheQueues())
        .because(LOOKS_A_QUEUE_UP + "; a member's stale and gone read the ResourceReads its prepare found");

    @ArchTest
    static final ArchRule THE_COORDINATOR_HOLD_AND_THE_STOP_MEMORY_DO_NOT_USE_THE_LEDGER = noClasses()
        .that(areNamedOrNested(COMMAND + ".CoordinatorHold").or(areNamedOrNested(COMMAND + ".RampStops")))
        .should().dependOnClassesThat().areAssignableTo(CommandLedger.class)
        .orShould().dependOnClassesThat().areAssignableTo(CommandQueues.class)
        .because(LOOKS_A_QUEUE_UP + "; the hold's final checks read the link's cache and the stop memory, and what a "
            + "ramp's pause needs of the ledger is handed to it as a commit and a check, made or found before");

    @ArchTest
    static final ArchRule THE_FINAL_CHECKS_OF_A_RELAY_MOVE_LOOK_NO_QUEUE_UP = noClasses()
        .that(areNamedOrNested(COMMAND + ".ReloadRunner").or(areNamedOrNested(COMMAND + ".ReloadSend"))
            .or(areNamedOrNested(COMMAND + ".ReloadGuard")).or(areNamedOrNested(COMMAND + ".RampCover")))
        .should(lookAQueueUpForARamp())
        .because(LOOKS_A_QUEUE_UP + "; a relay move's final checks read the ResourceReads found before the speaker "
            + "was read");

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

    /** Classes other than the named one and its nested and anonymous classes (it may be package-private). */
    private static DescribedPredicate<JavaClass> areNotNamed(String name) {
        return DescribedPredicate.describe("are not " + name + " or its nested classes",
            javaClass -> !javaClass.getName().equals(name) && !javaClass.getName().startsWith(name + "$"));
    }

    /** Holds for a method or lambda that calls the ledger or the queues. */
    private static ArchCondition<JavaCodeUnit> callTheLedgerOrTheQueues() {
        return new ArchCondition<>("call the ledger or the queues") {
            @Override
            public void check(JavaCodeUnit unit, ConditionEvents events) {
                Stream.concat(unit.getMethodCallsFromSelf().stream(), unit.getMethodReferencesFromSelf().stream())
                    .filter(call -> call.getTargetOwner().isAssignableTo(CommandLedger.class)
                        || call.getTargetOwner().isAssignableTo(CommandQueues.class))
                    .forEach(call -> events.add(SimpleConditionEvent.satisfied(unit, call.getDescription())));
            }
        };
    }

    /** Holds for a class that calls, or refers to, a ledger or queues method that looks a queue up for a ramp. */
    private static ArchCondition<JavaClass> lookAQueueUpForARamp() {
        return new ArchCondition<>("call ramp, rampAccepted or newerApplied on the ledger or the queues") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                Stream.concat(javaClass.getMethodCallsFromSelf().stream(),
                        javaClass.getMethodReferencesFromSelf().stream())
                    .filter(access -> access.getName().matches("ramp|rampAccepted|newerApplied")
                        && (access.getTargetOwner().isAssignableTo(CommandLedger.class)
                            || access.getTargetOwner().isAssignableTo(CommandQueues.class)))
                    .forEach(access -> events.add(SimpleConditionEvent.satisfied(javaClass, access.getDescription())));
            }
        };
    }

    /** The named class and its nested and anonymous classes. */
    private static DescribedPredicate<JavaClass> areNamedOrNested(String name) {
        return DescribedPredicate.describe("are " + name + " or its nested classes",
            javaClass -> javaClass.getName().equals(name) || javaClass.getName().startsWith(name + "$"));
    }

    private static DescribedPredicate<JavaClass> areNot(Class<?> type) {
        return DescribedPredicate.describe("are not " + type.getSimpleName() + " or its nested classes",
            javaClass -> !javaClass.getName().equals(type.getName())
                && !javaClass.getName().startsWith(type.getName() + "$"));
    }

    @ArchTest
    static final ArchRule THE_CODING_RULES_HOLD = ServiceRules.codingRules();
}
