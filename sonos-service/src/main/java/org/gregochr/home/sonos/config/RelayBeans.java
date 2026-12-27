package org.gregochr.home.sonos.config;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.sonos.command.CommandCounts;
import org.gregochr.home.sonos.command.RelayPlays;
import org.gregochr.home.sonos.command.RelaySupervisor;
import org.gregochr.home.sonos.command.ReloadQueue;
import org.gregochr.home.sonos.command.ReloadWindows;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosSettings;
import org.gregochr.home.sonos.upnp.link.SpeakerAddresses;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

/** The radio relay (docs/STEP-11.md). */
@Configuration(proxyBeanMethods = false)
public class RelayBeans {

    @Bean
    RelayRuntime relayRuntime(ObjectProvider<RelayNetwork> network, SonosSettings settings, SonosTransport transport,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new RelayRuntime(Optional.ofNullable(network.getIfAvailable()), settings, transport, ticker);
    }

    @Bean
    RelayDirectory relayDirectory(RelayRuntime runtime, SpeakerAddresses addresses, SonosSettings settings,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new RelayDirectory(ticker, runtime::create, addresses::ownAddress, settings.relayPort());
    }

    @Bean
    CommandCounts commandCounts(SonosTransport transport,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new CommandCounts(transport, ticker);
    }

    @Bean
    RelayPlays relayPlays(RelayDirectory directory, CommandCounts counts,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new RelayPlays(directory, counts, ticker);
    }

    @Bean
    ReloadWindows reloadWindows(@Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new ReloadWindows(ticker);
    }

    // The relay's own threads: a tick reads speakers and takes the state lock, which a link thread must not.
    @Bean(name = "relayExecutor", destroyMethod = "shutdownNow")
    ExecutorService relayExecutor() {
        return Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("sonos-relay-", 0).factory());
    }

    @Bean
    ReloadQueue reloadQueue(CommandQueues queues) {
        return new QueuedReloads(queues);
    }

    @Bean
    RelaySupervisor.Parts relayParts(RelayDirectory directory, RelayPlays plays, CommandCounts counts,
            ReloadQueue reloads, SonosTransport transport, RoomStates states, ReloadWindows windows) {
        return new RelaySupervisor.Parts(directory, plays, counts, reloads, transport, states, windows);
    }

    @Bean
    RelaySupervisor relaySupervisor(RelaySupervisor.Parts parts, @Qualifier("relayExecutor") ExecutorService executor,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new RelaySupervisor(parts, executor, ticker);
    }

    @Bean
    SmartInitializingSingleton listenForRelay(SonosTransport transport, RelaySupervisor supervisor,
            RelayRuntime runtime) {
        return () -> {
            transport.addListener(supervisor.listener());
            transport.addListener(runtime.listener());
        };
    }

    @Bean
    RelayClose relayClose(RelayRuntime runtime) {
        return new RelayClose(runtime);
    }

    @Bean
    @DependsOn("linkLifecycle")
    RelayLifecycle relayLifecycle(RelayRuntime runtime, RelayDirectory directory, RelaySupervisor supervisor,
            Scheduler scheduler, @Qualifier("relayExecutor") ExecutorService executor) {
        return new RelayLifecycle(runtime, directory, supervisor, scheduler, executor);
    }
}
