package org.gregochr.home.sonos.config;


import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.sonos.command.CommandCounts;
import org.gregochr.home.sonos.command.RelayPlays;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.platform.core.command.ReportedOnlineAvailability;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.gregochr.home.platform.web.openapi.ApiSummaries;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.command.RampIntake;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.RoomLookup;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosFamilyProjection;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.SonosSettings;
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
     * The owner's configuration, checked: a value that breaks a rule stops the service. Outside art is switched off
     * if the JDK is set to fetch what a certificate names ({@link OutsideArtGuard}).
     *
     * @param properties the {@code sonos} section
     * @return the settings
     */
    @Bean
    SonosSettings sonosSettings(SonosProperties properties) {
        return OutsideArtGuard.checked(properties.settings());
    }

    /**
     * The household's locks, which every command takes in the one order.
     *
     * @return the locks
     */
    @Bean
    HouseholdLocks householdLocks() {
        return new HouseholdLocks();
    }

    /**
     * The state assembler: the catalogue and each room's state, from what the speakers report.
     *
     * @param transport the speakers
     * @param reports where its work goes
     * @param settings the owner's configuration
     * @param locks the household's locks, one of which guards the assembler
     * @return the assembler
     */
    @Bean
    RoomStates roomStates(SonosTransport transport, DeviceReports reports, SonosSettings settings,
            HouseholdLocks locks) {
        return new RoomStates(transport, reports, settings, locks.stateLock());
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
        return new ReportedOnlineAvailability();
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
     * @param favourites the favourites cache, asked to read again when a favourite is found gone
     * @param ramps the ramp limits
     * @param relay what a play asks of the relay
     * @param counts the accepted commands of each room
     * @return the executor
     */
    @Bean
    CommandExecutor commandExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
            FavouritesCache favourites, SonosRampSettings ramps, RelayPlays relay, CommandCounts counts) {
        return new SonosExecutor(transport, states, locks, favourites::requestOnMiss, ramps, relay, counts);
    }

    /**
     * What every command endpoint does.
     *
     * @param lookup finds a room
     * @param transport the speakers
     * @param queues the command queues
     * @param settings the owner's configuration
     * @param favourites the favourites cache, asked to read again when an alias is not found
     * @param intake turns a ramp body into its command
     * @return the dispatcher
     */
    @Bean
    SonosCommands sonosCommands(RoomLookup lookup, SonosTransport transport, CommandQueues queues,
            SonosSettings settings, FavouritesCache favourites, RampIntake intake, CommandCounts counts) {
        return new SonosCommands(lookup, transport, queues, settings, favourites::requestOnMiss, intake, counts);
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
