package org.gregochr.home.hue.config;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeHealth;
import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.DeviceSink;
import org.gregochr.home.hue.catalogue.HueAvailability;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.PinRules;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.hue.command.HueCommands;
import org.gregochr.home.hue.command.HueExecutor;
import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.gregochr.home.platform.web.openapi.ApiSummaries;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires hue-service: the catalogue, and the executor and command dispatcher that the starter's queues and endpoints
 * build on. It only delegates: every rule lives in a plain class ({@code PinRules}, {@code CatalogueService}).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(HueProperties.class)
public class HueBeans {

    /**
     * Declares the service, which switches on the platform's queues, state store and {@code /v1} endpoints.
     *
     * @return the descriptor
     */
    @Bean
    ServiceDescriptor serviceDescriptor() {
        return new ServiceDescriptor(HueKinds.SERVICE);
    }

    /**
     * The owner's pins, checked.
     *
     * @param properties the {@code hue} section
     * @return the pins
     */
    @Bean
    Pins pins(HueProperties properties) {
        HueProperties.Pins pins = properties.pins();
        return PinRules.parse(pins.rooms(), pins.zones(), pins.scenes(), pins.lights());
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
     * The catalogue and the bridge's status, which the bridge client reports to.
     *
     * @param pins the owner's pins
     * @param sink where its work goes
     * @return the service
     */
    @Bean
    CatalogueService catalogueService(Pins pins, DeviceSink sink) {
        return new CatalogueService(pins, sink);
    }

    /**
     * Registers {@code bridge/home} once every bean exists, and so before the monitor starts. It cannot happen when
     * the catalogue service is built: registering needs the queues, which need the executor, which needs it.
     *
     * @param service the catalogue service
     * @return the initializer
     */
    @Bean
    SmartInitializingSingleton registerHome(CatalogueService service) {
        return service::start;
    }

    /**
     * Tells the queues that the bridge is offline, so a command gets 503 at once.
     *
     * @param service the catalogue service
     * @return the check
     */
    @Bean
    AvailabilityCheck availabilityCheck(CatalogueService service) {
        return new HueAvailability(service);
    }

    /**
     * The operations' summaries for the OpenAPI document, which the platform adds where springdoc is present.
     *
     * @return the summaries
     */
    @Bean
    ApiSummaries apiSummaries() {
        return HueApiSummaries.all();
    }

    /**
     * How the queues read lighting out of reported state.
     *
     * @return the projection
     */
    @Bean
    FamilyProjection familyProjection() {
        return new HueFamilyProjection();
    }

    /**
     * Runs commands against the bridge.
     *
     * @param client the bridge client
     * @param health told every result
     * @param service the catalogue service
     * @param queues the command queues, fetched when a command runs
     * @param monitor the monitor, asked to reconcile when a command finds a resource gone
     * @return the executor
     */
    @Bean
    CommandExecutor commandExecutor(BridgeClient client, BridgeHealth health, CatalogueService service,
            ObjectProvider<CommandQueues> queues, ObjectProvider<BridgeMonitor> monitor) {
        return new HueExecutor(client, health, service, queues::getObject, () -> monitor.getObject().reconcileNow());
    }

    /**
     * What every command endpoint does.
     *
     * @param service the catalogue service
     * @param queues the command queues
     * @return the dispatcher
     */
    @Bean
    HueCommands hueCommands(CatalogueService service, CommandQueues queues) {
        return new HueCommands(service, queues);
    }
}
