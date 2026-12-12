package org.gregochr.home.admin.client;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueReader;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HealthReader;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.StateReader;

/**
 * Reads the services over HTTP, every read of a page at the same time on the executor's threads, so a page takes as
 * long as its slowest read (at most one deadline) and not the sum.
 */
public final class HttpServiceSource implements ServiceSource {

    private static final String STATE = "/v1/state";
    private static final String CATALOGUE = "/v1/catalogue";

    private final ServiceClient sonos;
    private final ServiceClient hue;
    private final Optional<ServiceClient> deck;
    private final Executor executor;

    /**
     * Creates the source.
     *
     * @param sonos the client of sonos-service
     * @param hue the client of hue-service
     * @param deck the client of deck-adapter, or empty when the owner left {@code admin.deck-url} blank
     * @param executor what runs the reads, a virtual-thread executor
     */
    public HttpServiceSource(ServiceClient sonos, ServiceClient hue, Optional<ServiceClient> deck,
            Executor executor) {
        this.sonos = sonos;
        this.hue = hue;
        this.deck = deck;
        this.executor = executor;
    }

    @Override
    public DevicesReads devices() {
        CompletableFuture<Read<SonosState>> sonosState = async(
            () -> sonos.get(STATE, "state").flatMap(StateReader::sonos));
        CompletableFuture<Read<Catalogue>> sonosCatalogue = async(
            () -> sonos.get(CATALOGUE, "catalogue").flatMap(CatalogueReader::sonos));
        CompletableFuture<Read<HueState>> hueState = async(
            () -> hue.get(STATE, "state").flatMap(StateReader::hue));
        CompletableFuture<Read<Catalogue>> hueCatalogue = async(
            () -> hue.get(CATALOGUE, "catalogue").flatMap(CatalogueReader::hue));
        CompletableFuture<Read<Health>> deckHealth = async(this::deckHealth);
        return new DevicesReads(sonosState.join(), sonosCatalogue.join(), hueState.join(), hueCatalogue.join(),
            deck.isPresent(), deckHealth.join());
    }

    private Read<Health> deckHealth() {
        return deck.map(client -> client.getHealth("/actuator/health").flatMap(HealthReader::read))
            .orElseGet(() -> new Read.Missing<>("not configured"));
    }

    private <T> CompletableFuture<T> async(Supplier<T> read) {
        return CompletableFuture.supplyAsync(read, executor);
    }
}
