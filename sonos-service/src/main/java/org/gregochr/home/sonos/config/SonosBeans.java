package org.gregochr.home.sonos.config;

import java.time.Clock;

import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.web.ServiceDescriptor;
import org.gregochr.home.platform.web.openapi.ApiSummaries;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.DeviceSink;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.RoomLookup;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosAvailability;
import org.gregochr.home.sonos.room.SonosFamilyProjection;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.SonosSettings;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires sonos-service: the settings, the assembler, and the executor and command dispatcher that the starter's
 * queues and endpoints build on. It only delegates: every rule lives in a plain class.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SonosProperties.class)
public class SonosBeans {

    /**
     * Declares the service, which switches on the platform's queues, state store and {@code /v1} endpoints.
     *
     * @return the descriptor
     */
    @Bean
    ServiceDescriptor serviceDescriptor() {
        return new ServiceDescriptor(SonosKinds.SERVICE);
    }

    /**
     * The owner's configuration, checked: a value that breaks a rule stops the service.
     *
     * @param properties the {@code sonos} section
     * @return the settings
     */
    @Bean
    SonosSettings sonosSettings(SonosProperties properties) {
        return properties.settings();
    }

    /**
     * Where registrations, reports and occurrences go.
     *
     * @param queues the command queues, fetched when first used
     * @param store the state store
     * @return the sink
     */
    @Bean
    DeviceSink deviceSink(ObjectProvider<CommandQueues> queues, StateStore store) {
        return new QueueSink(queues, store);
    }

    /**
     * The household's locks, which every command takes in the one order.
     *
     * @param clock the platform's clock
     * @return the locks
     */
    @Bean
    HouseholdLocks householdLocks(Clock clock) {
        return new HouseholdLocks(clock);
    }

    /**
     * The state assembler: the catalogue and each room's state, from what the speakers report.
     *
     * @param transport the speakers
     * @param sink where its work goes
     * @param settings the owner's configuration
     * @param locks the household's locks, one of which guards the assembler
     * @return the assembler
     */
    @Bean
    RoomStates roomStates(SonosTransport transport, DeviceSink sink, SonosSettings settings,
            HouseholdLocks locks) {
        return new RoomStates(transport, sink, settings, locks.stateLock());
    }

    /**
     * Finds a room by the key in a path.
     *
     * @param states the assembler
     * @return the lookup
     */
    @Bean
    RoomLookup roomLookup(RoomStates states) {
        return new RoomLookup(states);
    }

    /**
     * Tells the queues that a room's speaker is offline, so a command gets 503 at once.
     *
     * @return the check
     */
    @Bean
    AvailabilityCheck availabilityCheck() {
        return new SonosAvailability();
    }

    /**
     * How the queues read volume and grouping out of reported state.
     *
     * @return the projection
     */
    @Bean
    FamilyProjection familyProjection() {
        return new SonosFamilyProjection();
    }

    /**
     * Runs commands against the speakers.
     *
     * @param transport the speakers
     * @param states the assembler
     * @param locks the household's locks
     * @param queues the command queues, fetched when a command runs
     * @param favourites the favourites cache, asked to read again when a favourite is found gone
     * @param clock the platform's clock, for the waits between a regroup's verifying reads
     * @return the executor
     */
    @Bean
    CommandExecutor commandExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
            ObjectProvider<CommandQueues> queues, FavouritesCache favourites, Clock clock) {
        return new SonosExecutor(transport, states, locks, queues::getObject, favourites::request, clock);
    }

    /**
     * What every command endpoint does.
     *
     * @param lookup finds a room
     * @param transport the speakers
     * @param queues the command queues
     * @param settings the owner's configuration
     * @param favourites the favourites cache, asked to read again when an alias is not found
     * @return the dispatcher
     */
    @Bean
    SonosCommands sonosCommands(RoomLookup lookup, SonosTransport transport, CommandQueues queues,
            SonosSettings settings, FavouritesCache favourites) {
        return new SonosCommands(lookup, transport, queues, settings, favourites::request);
    }

    /**
     * The operations' summaries for the OpenAPI document, which the platform adds where springdoc is present.
     *
     * @return the summaries
     */
    @Bean
    ApiSummaries apiSummaries() {
        return SonosApiSummaries.all();
    }
}
