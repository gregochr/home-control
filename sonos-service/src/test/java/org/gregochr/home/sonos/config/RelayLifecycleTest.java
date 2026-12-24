package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.Security;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.command.CommandCounts;
import org.gregochr.home.sonos.command.RelayPlays;
import org.gregochr.home.sonos.command.RelaySupervisor;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.testing.Marker;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** The relay's start and stop, and the JVM setting it needs (docs/STEP-11.md 3.5, 3.7 and 7). */
class RelayLifecycleTest {

    @Test
    void aFailedNameLookupIsRememberedForOneSecondOnly() throws Exception {
        Class.forName(SonosServiceApplication.class.getName(), true, getClass().getClassLoader());

        assertThat(Security.getProperty("networkaddress.cache.negative.ttl")).isEqualTo("1");
    }

    @Test
    void theTickRunsEverySecondAndStoppingHandsARoomOnTheRelayBackFirst() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            List<Favourite> favourites = List.of(new Favourite("FV:2/1", "Radio One", FavouriteType.INSTANT_PLAY,
                "x-sonosapi-stream:s1", "<DIDL/>", "object.item.audioItem.audioBroadcast"));
            rig.states.favouritesLoaded(favourites);
            rig.sonos.favouritesAre(new CallResult.Ok<>(favourites));
            CommandCounts counts = new CommandCounts(rig.sonos);
            RelayDirectory directory = new RelayDirectory(rig.time.ticker(), address -> null, Optional::empty, 1);
            RelayPlays plays = new RelayPlays(directory, counts, rig.time.ticker());
            RelaySupervisor supervisor = new RelaySupervisor(new RelaySupervisor.Parts(directory, plays, counts,
                new QueuedReloads(rig.queues), rig.sonos, rig.states, rig.relayHook.windows), Runnable::run,
                rig.time.ticker(), rig.scheduler);
            RelayRuntime runtime = new RelayRuntime(Optional.empty(), rig.settings, rig.sonos, rig.time.ticker());
            RelayLifecycle lifecycle =
                new RelayLifecycle(runtime, directory, supervisor, rig.scheduler, Runnable::run);
            String relay = "x-rincon-mp3radio://192.0.2.20:8791/radio/" + FavouriteIds.of("FV:2/1")
                + "-0000000000000000";

            lifecycle.start();
            assertThat(lifecycle.isRunning()).isTrue();
            rig.sonos.addListener(supervisor.listener());
            rig.sonos.transportOf(1, TransportState.PLAYING);
            rig.sonos.loadedOf(1, relay, null);
            rig.sonos.report(1, new PlayerReport(TransportState.PLAYING, relay, SourceKind.RADIO, null, null, null,
                TrackState.ABSENT, null, null, null));
            rig.states.relayStatus("unreachable");

            // A second later the tick has run: it shows the relay's state again.
            rig.scheduler.advance(Duration.ofMillis(999));
            assertThat(household(rig)).contains("relay=unreachable");
            lifecycle.stop();
            rig.await(rig.queues.enqueue(rig.room(1), new Marker(), "marker"));

            assertThat(rig.sonos.calls()).contains("load(1,own,play)");
            assertThat(lifecycle.isRunning()).isFalse();
            assertThat(lifecycle.getPhase()).isEqualTo(Integer.MAX_VALUE);
        }
    }

    @Test
    void theTickIsCancelledByStopping() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CommandCounts counts = new CommandCounts(rig.sonos);
            RelayDirectory directory = new RelayDirectory(rig.time.ticker(), address -> null, Optional::empty, 1);
            RelaySupervisor supervisor = new RelaySupervisor(new RelaySupervisor.Parts(directory,
                new RelayPlays(directory, counts, rig.time.ticker()), counts, new QueuedReloads(rig.queues),
                rig.sonos, rig.states, rig.relayHook.windows), Runnable::run, rig.time.ticker(), rig.scheduler);
            RelayLifecycle lifecycle = new RelayLifecycle(
                new RelayRuntime(Optional.empty(), rig.settings, rig.sonos, rig.time.ticker()), directory,
                supervisor, rig.scheduler, Runnable::run);
            lifecycle.start();
            rig.states.relayStatus("unreachable");
            rig.scheduler.advance(Duration.ofSeconds(1));
            assertThat(household(rig)).contains("relay=off");

            lifecycle.stop();
            rig.states.relayStatus("unreachable");
            rig.scheduler.advance(Duration.ofSeconds(2));

            assertThat(household(rig)).contains("relay=unreachable");
        }
    }

    @Test
    void stoppingWithoutStartingAndWhileInterruptedStillClosesAndKeepsTheInterrupt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CommandCounts counts = new CommandCounts(rig.sonos);
            RelayDirectory directory = new RelayDirectory(rig.time.ticker(), address -> null, Optional::empty, 1);
            RelaySupervisor supervisor = new RelaySupervisor(new RelaySupervisor.Parts(directory,
                new RelayPlays(directory, counts, rig.time.ticker()), counts, new QueuedReloads(rig.queues),
                rig.sonos, rig.states, rig.relayHook.windows), Runnable::run, rig.time.ticker(), rig.scheduler);
            RelayLifecycle lifecycle = new RelayLifecycle(
                new RelayRuntime(Optional.empty(), rig.settings, rig.sonos, rig.time.ticker()), directory,
                supervisor, rig.scheduler, Runnable::run);

            Thread.currentThread().interrupt();
            lifecycle.stop();

            assertThat(Thread.interrupted()).isTrue();
            assertThat(lifecycle.isRunning()).isFalse();
        }
    }

    private static String household(SonosRig rig) {
        return rig.store.get(org.gregochr.home.sonos.room.SonosKinds.HOME).reported().toString();
    }
}
