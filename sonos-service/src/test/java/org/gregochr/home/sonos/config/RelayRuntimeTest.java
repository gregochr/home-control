package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.relay.Upstream;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.SonosSettings;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The relay's sockets: when it is on, and whom it admits (docs/STEP-11.md 3.7 and 4). */
@Timeout(30)
class RelayRuntimeTest {

    private final FakeSonos sonos = new FakeSonos();
    private final AtomicInteger opened = new AtomicInteger();
    private final AtomicBoolean upstreamClosed = new AtomicBoolean();
    private RelayRuntime runtime;

    /** An upstream that notes it was closed, and never reaches a station. */
    private final class ClosedUpstream implements Upstream, AutoCloseable {

        @Override
        public Stream open(org.gregochr.home.sonos.relay.StationAddress address,
                           org.gregochr.home.platform.core.time.Deadline deadline) throws IOException {
            throw new IOException("no station in a test");
        }

        @Override
        public void close() {
            upstreamClosed.set(true);
        }
    }

    private RelayNetwork network(int port, boolean fetchesOff, GeneralSecurityException failure) {
        return new RelayNetwork(ignored -> new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
            () -> fetchesOff, () -> {
                opened.incrementAndGet();
                if (failure != null) {
                    throw failure;
                }
                return new ClosedUpstream();
            });
    }

    private RelayDirectory start(Optional<RelayNetwork> network, SonosSettings settings) {
        runtime = new RelayRuntime(network, settings, sonos, System::nanoTime);
        RelayDirectory directory = new RelayDirectory(System::nanoTime, runtime::create, Optional::empty, 8791);
        runtime.start(directory);
        return directory;
    }

    @AfterEach
    void stop() {
        if (runtime != null) {
            runtime.close();
        }
    }

    private static SonosSettings on() {
        return TestSettings.defaults();
    }

    @Test
    void withAnOpenPortTheRelayIsOnAndClosingItClosesTheUpstream() {
        RelayDirectory directory = start(Optional.of(network(0, true, null)), on());

        assertThat(directory.status()).isEqualTo("on");
        runtime.close();
        assertThat(upstreamClosed).isTrue();
    }

    @Test
    void theRelayIsClosedOnePhaseAfterTheQueuesHaveDrained() {
        start(Optional.of(network(0, true, null)), on());
        RelayClose close = new RelayClose(runtime);
        close.start();
        assertThat(close.isRunning()).isTrue();
        assertThat(upstreamClosed).isFalse();

        close.stop();

        assertThat(upstreamClosed).isTrue();
        assertThat(close.isRunning()).isFalse();
        assertThat(close.getPhase()).isEqualTo(Integer.MAX_VALUE - 1);
    }

    @Test
    void withNoNetworkOrSwitchedOffNothingIsOpened() {
        assertThat(start(Optional.empty(), on()).status()).isEqualTo("off");
        SonosSettings off = TestSettings.relay(false, 8791);

        assertThat(start(Optional.of(network(0, true, null)), off).status()).isEqualTo("off");

        assertThat(opened).hasValue(0);
    }

    @Test
    void withCertificateFetchesOnTheRelayIsOffAndTheUpstreamIsNeverAskedFor() {
        try (LogCapture log = new LogCapture(RelayRuntime.class)) {
            assertThat(start(Optional.of(network(0, false, null)), on()).status()).isEqualTo("off");

            assertThat(log.messages())
                .containsExactly("The radio relay is off: a JDK setting lets a certificate cause a fetch");
        }

        assertThat(opened).hasValue(0);
    }

    @Test
    void anUpstreamThatCannotBeMadeLeavesTheRelayOff() {
        RelayNetwork failing = network(0, true, new GeneralSecurityException("no trust store"));

        assertThat(start(Optional.of(failing), on()).status()).isEqualTo("off");
    }

    @Test
    void aPortThatIsTakenLeavesTheRelayOffAndTheServiceGoesOn() throws Exception {
        try (ServerSocket taken = new ServerSocket()) {
            taken.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));

            try (LogCapture log = new LogCapture(RelayRuntime.class)) {
                RelayDirectory directory = start(Optional.of(network(taken.getLocalPort(), true, null)), on());

                assertThat(directory.status()).isEqualTo("off");
                assertThat(log.messages()).containsExactly(
                    "The radio relay is off: its port " + on().relayPort() + " could not be opened");
            }
            assertThat(upstreamClosed).isTrue();
        }
    }

    @Test
    void onlyAKnownSpeakersAddressIsAdmitted() throws Exception {
        start(Optional.of(network(0, true, null)), on());

        assertThat(answer()).isEmpty();

        sonos.publish(Topologies.of(1, 1));

        assertThat(answer()).startsWith("HTTP/1.1 404");
    }

    @Test
    void aSpeakerThatHasLeftTheHouseholdIsStillAdmitted() throws Exception {
        start(Optional.of(network(0, true, null)), on());
        sonos.addListener(runtime.listener());
        sonos.publish(Topologies.of(1, 1));
        sonos.publish(Topologies.of(2));

        assertThat(answer()).startsWith("HTTP/1.1 404");
    }

    @Test
    void anUnknownAddressHasTheHouseholdReadAgain() throws Exception {
        start(Optional.of(network(0, true, null)), on());
        sonos.publish(elsewhere());

        assertThat(answer()).isEmpty();

        assertThat(sonos.calls()).containsExactly("refresh(1,ZONE_GROUP_TOPOLOGY)");
    }

    /** A household whose one speaker is not where the test connects from. */
    private static Topology elsewhere() {
        Topology here = Topologies.of(1, 1);
        Player player = here.players().get(0);
        return new Topology(List.of(new Player(player.id(), player.roomName(), new InetSocketAddress(
            InetAddress.ofLiteral("192.0.2.10"), 1400), 1)), here.groups(), List.of(), List.of(), 1);
    }

    @Test
    void aPathThatIsNoFavouriteIdIsNotFound() throws Exception {
        start(Optional.of(network(0, true, null)), on());
        sonos.publish(Topologies.of(1, 1));

        assertThat(answer("/radio/not-an-id")).startsWith("HTTP/1.1 404");
    }

    @Test
    void anAddressOfAReplacedVersionIsNotFound() throws Exception {
        String id = "0123456789abcdef";
        RelayDirectory directory = start(Optional.of(network(0, true, null)), on());
        sonos.publish(Topologies.of(1, 1));
        directory.learn(id, "x-sonosapi-stream:s2", new org.gregochr.home.sonos.relay.StationAddress(
            "http://stream.example.com/one"));
        var replaced = org.gregochr.home.sonos.room.RelayKey.of(id, "x-sonosapi-stream:s1");

        assertThat(answer("/radio/" + id + "-" + replaced.version())).startsWith("HTTP/1.1 404");
    }

    @Test
    void aStationCannotBeMadeWhileTheRelayIsOff() {
        start(Optional.empty(), on());

        assertThatThrownBy(() -> runtime.create(new org.gregochr.home.sonos.relay.StationAddress(
            "http://stream.example.com/one"))).isInstanceOf(NullPointerException.class)
            .hasMessage("the relay is off");
    }

    @Test
    void anUpstreamThatFailsToCloseIsLoggedAndLeftAtThat() {
        RelayNetwork network = new RelayNetwork(ignored -> new InetSocketAddress(InetAddress.getLoopbackAddress(),
            0), () -> true, () -> new FailingUpstream());
        start(Optional.of(network), on());

        assertThatCode(runtime::close).doesNotThrowAnyException();
    }

    /** An upstream whose close fails. */
    private static final class FailingUpstream implements Upstream, AutoCloseable {

        @Override
        public Stream open(org.gregochr.home.sonos.relay.StationAddress address,
                           org.gregochr.home.platform.core.time.Deadline deadline) throws IOException {
            throw new IOException("no station in a test");
        }

        @Override
        public void close() throws IOException {
            throw new IOException("will not close");
        }
    }

    private String answer() throws IOException {
        return answer("/radio/0123456789abcdef");
    }

    /** What the server says to a request for the path; empty if it hangs up unheard. */
    private String answer(String path) throws IOException {
        try (Socket client = new Socket(InetAddress.getLoopbackAddress(), runtime.port())) {
            client.setSoTimeout(10_000);
            try {
                client.getOutputStream().write(("GET " + path + " HTTP/1.0\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
                return new String(client.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
            } catch (SocketException reset) {
                return "";
            }
        }
    }
}
