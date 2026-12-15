package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import org.gregochr.home.sonos.testing.DiscoveryIdle;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.gregochr.home.sonos.upnp.link.MulticastSsdpChannel;
import org.gregochr.home.sonos.upnp.link.SsdpChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/** Startup: what stops it, and what the documented defaults are. */
@Tag("spring")
class StartupTest {

    private static final String PORT = "--server.port=0";

    private static SpringApplicationBuilder builder(String... extra) {
        List<String> properties = new ArrayList<>();
        properties.addAll(List.of(extra));
        return new SpringApplicationBuilder(SonosServiceApplication.class, ApiStubs.class)
            .profiles("test").web(WebApplicationType.SERVLET).properties(properties.toArray(String[]::new));
    }

    private final List<SonosLink> started = new ArrayList<>();

    /** Notes the link of a context that started, so that its discovery is waited for once the context is closed. */
    private ConfigurableApplicationContext tracked(ConfigurableApplicationContext context) {
        started.add(context.getBean(SonosLink.class));
        return context;
    }

    @AfterEach
    void noRoundOutlivesTheTest() {
        started.forEach(DiscoveryIdle::await);
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private void failsWith(SpringApplicationBuilder builder, String... fragments) {
        assertThatThrownBy(() -> builder.run(PORT).close()).satisfies(failure -> {
            String messages = failure.getMessage() + " " + rootCause(failure).getMessage();
            for (String fragment : fragments) {
                assertThat(messages).contains(fragment);
            }
        });
    }

    @Test
    void aBadVolumeStepStopsStartup() {
        failsWith(builder("sonos.volume-step=0"), "sonos.volume-step");
    }

    @Test
    void aBadMaxVolumeStopsStartup() {
        failsWith(builder("sonos.max-volume=101"), "sonos.max-volume");
    }

    @Test
    void aGroupThatIsNotLinkLocalMulticastStopsStartupNamingTheSetting() {
        // Command-line arguments, because application.yaml gives the group a default that plain properties lose to.
        assertThatThrownBy(() -> builder().run(PORT, "--sonos.mdns-group=192.0.2.5").close())
            .hasStackTraceContaining("sonos.mdns-group must be a multicast address");
        assertThatThrownBy(() -> builder().run(PORT, "--sonos.mdns-group=not-an-address").close())
            .hasStackTraceContaining("sonos.mdns-group must be an IPv4 literal");
    }

    @Test
    void aBadGroupIsIgnoredWhenMdnsIsOff() {
        try (ConfigurableApplicationContext context = tracked(builder().run(PORT, "--sonos.mdns-group=not-an-address",
            "--sonos.mdns=false"))) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    @Test
    void aBadHouseholdStopsStartup() {
        failsWith(builder("sonos.household=not-a-hash"), "sonos.household");
    }

    @Test
    void aSeedThatIsNotAnIpv4LiteralStopsStartup() {
        failsWith(builder("sonos.seed-ips[0]=speaker.local"), "IPv4");
    }

    @Test
    void aBadPerRoomCapStopsStartup() {
        failsWith(builder("sonos.max-volume-per-room.Bad Key=30"), "sonos.max-volume-per-room");
    }

    @Test
    void theDefaultsAreThoseOfTheDocumentedConfiguration() {
        try (ConfigurableApplicationContext context = tracked(builder().run(PORT))) {
            Environment environment = context.getEnvironment();
            assertThat(environment.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
            assertThat(environment.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
            assertThat(environment.getProperty("spring.application.name")).isEqualTo("sonos-service");
            assertThat(environment.getProperty("sonos.mdns-group")).isEqualTo("224.0.0.251");
            assertThat(context.getBean(FakeSonos.class)).isNotNull();
        }
    }

    @Test
    void theJdkHttpServerNeverLogsRequestLinesEvenWithTheRootLoggerAtDebug() {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Level before = root.getLevel();
        try (ConfigurableApplicationContext context = tracked(builder("logging.level.root=DEBUG").run(PORT))) {
            assertThat(context).isNotNull();
            assertThat(root.getLevel()).as("the root really is at debug").isEqualTo(Level.DEBUG);
            for (String name : List.of("com.sun.net.httpserver", "sun.net.httpserver")) {
                Logger logger = (Logger) LoggerFactory.getLogger(name);
                assertThat(logger.getEffectiveLevel().isGreaterOrEqual(Level.WARN)).as(name).isTrue();
                assertThat(System.getLogger(name).isLoggable(System.Logger.Level.DEBUG)).as(name).isFalse();
                assertThat(System.getLogger(name).isLoggable(System.Logger.Level.INFO)).as(name).isFalse();
            }
        } finally {
            root.setLevel(before);
        }
    }

    @Test
    void outsideTheTestProfileAMissingConfigYamlStopsStartup() {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(SonosServiceApplication.class)
            .profiles("production");
        assertThatThrownBy(() -> builder.run(PORT).close()).hasStackTraceContaining("/config/config.yaml");
    }

    private static int freePort() throws IOException {
        try (DatagramSocket socket = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    @Test
    void outsideTheTestProfileTheProductionNetworkBeansAreUsedOnConfiguredPorts(@TempDir Path directory)
            throws Exception {
        int eventPort = freePort();
        int ssdpPort = freePort();
        Path config = Files.writeString(directory.resolve("config.yaml"), "sonos:\n  advertise-ip: 127.0.0.1\n"
            + "  mdns: false\n  event-port: " + eventPort + "\n  ssdp-port: " + ssdpPort + "\n");

        try (ConfigurableApplicationContext context = tracked(new SpringApplicationBuilder(
            SonosServiceApplication.class).profiles("production").web(WebApplicationType.SERVLET)
            .run(PORT, "--sonos.config-file=" + config))) {
            String factory = "networkBeans";
            for (String name : List.of("linkSettings", "speakerEndpointPolicy", "ssdpChannel")) {
                assertThat(context.getBeanFactory().getBeanDefinition(name).getFactoryBeanName()).as(name)
                    .isEqualTo(factory);
            }
            assertThat(context.getBean(LinkSettings.class).eventBind().getPort()).isEqualTo(eventPort);
            assertThat(context.getBean(LinkSettings.class).mdnsChannels()).as("mdns is off, so no 5353").isEmpty();
            assertThat(context.getBean(SpeakerEndpointPolicy.class).accepts(new InetSocketAddress("192.0.2.9", 1400)))
                .isTrue();
            MulticastSsdpChannel channel = (MulticastSsdpChannel) context.getBean(SsdpChannel.class);
            assertThat(channel.outgoingInterface().isLoopbackAddress()).as("searches leave by loopback").isTrue();
            assertThat(channel.timeToLive()).as("searches stay on this host").isZero();
        }
    }
}
