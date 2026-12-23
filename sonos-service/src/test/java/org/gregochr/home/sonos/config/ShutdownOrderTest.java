package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.DiscoveryIdle;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * The shutdown order of STEP-4 "Lifecycle": the link stops scheduling (step 1) <strong>before</strong> the queues
 * stop accepting and drain (step 2), and only then are the subscriptions closed (step 3) and the listener stopped
 * (step 4). The link is wrapped in a spy that records each of its shutdown calls, with what a command enqueued at
 * that moment is told, so a reversed order shows as a different list; there is no timing in it.
 */
@Tag("spring")
class ShutdownOrderTest {

    private static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    /** Wraps the link so that each shutdown call notes what the queues do at that moment. */
    @TestConfiguration(proxyBeanMethods = false)
    static class RecordingLink {

        @Bean
        static BeanPostProcessor recordingLink(ObjectProvider<CommandQueues> queues) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (bean instanceof RelayLifecycle relay) {
                        RelayLifecycle spied = Mockito.spy(relay);
                        doAnswer(call -> note("stopRelay", queues, call.callRealMethod())).when(spied).stop();
                        return spied;
                    }
                    if (!(bean instanceof SonosLink link)) {
                        return bean;
                    }
                    SonosLink spy = Mockito.spy(link);
                    doAnswer(call -> note("stopScheduling", queues, call.callRealMethod())).when(spy)
                        .stopScheduling();
                    doAnswer(call -> note("unsubscribeAll", queues, call.callRealMethod())).when(spy)
                        .unsubscribeAll();
                    doAnswer(call -> note("stopListener", queues, call.callRealMethod())).when(spy).stopListener();
                    return spy;
                }
            };
        }

        private static Object note(String call, ObjectProvider<CommandQueues> queues, Object result) {
            EVENTS.add(call + " while the queues " + acceptance(queues.getObject()));
            return result;
        }

        /**
         * Whether the queues still take commands. {@code CommandQueues.enqueue} checks that it is accepting before
         * anything else, so SHUTTING_DOWN means they have stopped and any other outcome (an accepted command, or an
         * offline or unknown resource, which only a later check raises) means they have not.
         */
        private static String acceptance(CommandQueues queues) {
            try {
                queues.enqueue(SonosKinds.HOME, new TransportSpec(TransportSpec.Action.PAUSE), "probe");
                return "accept";
            } catch (CommandRejectedException refused) {
                return ProblemType.SHUTTING_DOWN == refused.problem().type() ? "refuse" : "accept";
            }
        }
    }

    private SonosLink link;

    @AfterEach
    void noRoundOutlivesTheTest() {
        DiscoveryIdle.await(link);
    }

    @Test
    void theLinkStopsSchedulingWhileTheQueuesAcceptAndTheRestFollowOnceTheyRefuse() {
        EVENTS.clear();
        ConfigurableApplicationContext context = new SpringApplicationBuilder(SonosServiceApplication.class,
            ApiStubs.class, RecordingLink.class).profiles("test").web(WebApplicationType.SERVLET)
            .run("--server.port=0");
        link = context.getBean(SonosLink.class);

        context.close();

        assertThat(EVENTS).containsExactly(
            "stopRelay while the queues accept",
            "stopScheduling while the queues accept",
            "unsubscribeAll while the queues refuse",
            "stopListener while the queues refuse");
    }
}
