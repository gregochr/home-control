package org.gregochr.home.admin.client;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueReader;
import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HealthReader;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.HueStatus;
import org.gregochr.home.admin.read.MusicCatalogue;
import org.gregochr.home.admin.read.MusicData;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.MusicLibrary;
import org.gregochr.home.admin.read.MusicPageReads;
import org.gregochr.home.admin.read.MusicQuery;
import org.gregochr.home.admin.read.MusicReader;
import org.gregochr.home.admin.read.MusicResult;
import org.gregochr.home.admin.read.MusicStation;
import org.gregochr.home.admin.read.MusicStatusReads;
import org.gregochr.home.admin.read.Outcome;
import org.gregochr.home.admin.read.OutcomeReader;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.ServiceCommands;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.SonosStatus;
import org.gregochr.home.admin.read.StateReader;
import org.gregochr.home.admin.read.StatusReader;
import tools.jackson.databind.JsonNode;

/**
 * Reads the services over HTTP, every read of a page at the same time on the executor's threads, so a page takes as
 * long as its slowest read (at most one deadline) and not the sum.
 */
public final class HttpServiceSource implements ServiceSource {

    private static final String STATE = "/v1/state";
    private static final String CATALOGUE = "/v1/catalogue";
    private static final String COMMANDS = "/v1/commands";
    private static final String SEARCH = "/v1/search";
    private static final String HEALTH = "/actuator/health";

    /** The most outcomes a service lists: its own cap. */
    private static final int COMMANDS_LIMIT = 200;

    private final ServiceClient sonos;
    private final ServiceClient hue;
    private final Optional<ServiceClient> deck;
    private final Optional<MusicClients> music;
    private final Executor executor;

    /**
     * Creates the source.
     *
     * @param sonos the client of sonos-service
     * @param hue the client of hue-service
     * @param deck the client of deck-adapter, or empty when the owner left {@code admin.deck-url} blank
     * @param music the clients of music-service, or empty when the owner left {@code admin.music-url} blank
     * @param executor what runs the reads, a virtual-thread executor
     */
    public HttpServiceSource(ServiceClient sonos, ServiceClient hue, Optional<ServiceClient> deck,
            Optional<MusicClients> music, Executor executor) {
        this.sonos = sonos;
        this.hue = hue;
        this.deck = deck;
        this.music = music;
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
        CompletableFuture<MusicHealth> musicHealth = async(this::musicHealth);
        return new DevicesReads(sonosState.join(), sonosCatalogue.join(), hueState.join(), hueCatalogue.join(),
            deck.isPresent(), deckHealth.join(), musicHealth.join());
    }

    @Override
    public CommandsReads commands(CommandsQuery query) {
        String listPath = listPath(query);
        Parts<SonosState, SonosStatus> sonosParts = parts(sonos, query.shows(CommandsQuery.SONOS), listPath,
            StateReader::sonos, StatusReader::sonos);
        Parts<HueState, HueStatus> hueParts = parts(hue, query.shows(CommandsQuery.HUE), listPath, StateReader::hue,
            StatusReader::hue);
        CompletableFuture<Read<Health>> deckHealth = async(this::deckHealth);
        CompletableFuture<Read<Outcome>> detail = async(() -> detail(query));
        CompletableFuture<MusicHealth> musicHealth = async(this::musicHealth);
        CompletableFuture<Read<MusicLibrary>> library = library();
        return new CommandsReads(query, sonosParts.join(), hueParts.join(), deck.isPresent(), deckHealth.join(),
            detail.join(), new MusicStatusReads(musicHealth.join(), library.join()));
    }

    @Override
    public MusicPageReads music(MusicQuery query) {
        CompletableFuture<Read<SonosState>> sonosState = async(
            () -> sonos.get(STATE, "state").flatMap(StateReader::sonos));
        CompletableFuture<Read<HueState>> hueState = async(
            () -> hue.get(STATE, "state").flatMap(StateReader::hue));
        CompletableFuture<Read<Health>> deckHealth = async(this::deckHealth);
        CompletableFuture<MusicHealth> musicHealth = async(this::musicHealth);
        CompletableFuture<Read<MusicLibrary>> library = library();
        CompletableFuture<Read<MusicCatalogue>> catalogue = music.map(clients -> async(
                () -> clients.reads().get(CATALOGUE, "catalogue").flatMap(MusicReader::catalogue)))
            .orElseGet(() -> CompletableFuture.completedFuture(new Read.Missing<>(MusicHealth.NOT_CONFIGURED)));
        // The search waits for the catalogue: with no music.country there is nothing to ask for.
        CompletableFuture<Read<List<MusicResult>>> search = catalogue.thenCompose(read -> search(query, read));
        CompletableFuture<Read<List<MusicStation>>> stations = music.isPresent()
            ? async(() -> sonos.get(CATALOGUE, "catalogue").flatMap(MusicReader::stations))
            : CompletableFuture.completedFuture(new Read.Missing<>(MusicHealth.NOT_CONFIGURED));
        return new MusicPageReads(query, sonosState.join(), hueState.join(), deck.isPresent(), deckHealth.join(),
            musicHealth.join(), new MusicData(library.join(), catalogue.join(), search.join(), stations.join()));
    }

    private CompletableFuture<Read<MusicLibrary>> library() {
        return music.map(clients -> async(() -> clients.reads().get(STATE, "state").flatMap(MusicReader::library)))
            .orElseGet(() -> CompletableFuture.completedFuture(new Read.Missing<>(MusicHealth.NOT_CONFIGURED)));
    }

    private CompletableFuture<Read<List<MusicResult>>> search(MusicQuery query, Read<MusicCatalogue> catalogue) {
        boolean off = catalogue instanceof Read.Got<MusicCatalogue> got && !got.value().searchable();
        if (music.isEmpty() || !query.searches() || off) {
            return CompletableFuture.completedFuture(new Read.Missing<>(CommandsReads.NOT_READ));
        }
        String path = SEARCH + "?provider=" + MusicQuery.PROVIDER + "&type=" + query.type() + "&q="
            + URLEncoder.encode(query.term(), StandardCharsets.UTF_8);
        ServiceClient client = music.orElseThrow().search();
        return async(() -> client.getNamingProblems(path, "search").flatMap(MusicReader::search));
    }

    private MusicHealth musicHealth() {
        return music.map(clients -> new MusicHealth(true,
                clients.reads().getHealth(HEALTH).flatMap(HealthReader::read)))
            .orElse(MusicHealth.NONE);
    }

    /** What is asked of a service: the filters it understands, passed on already checked and encoded. */
    private static String listPath(CommandsQuery query) {
        StringBuilder path = new StringBuilder(COMMANDS).append("?limit=").append(COMMANDS_LIMIT);
        if (!query.client().isEmpty()) {
            path.append("&client=").append(URLEncoder.encode(query.client(), StandardCharsets.UTF_8));
        }
        if (!query.resource().isEmpty()) {
            path.append("&resource=").append(URLEncoder.encode(query.resource(), StandardCharsets.UTF_8));
        }
        return path.toString();
    }

    private Read<Outcome> detail(CommandsQuery query) {
        if (!query.hasId()) {
            return new Read.Missing<>(CommandsReads.NOT_READ);
        }
        ServiceClient client = CommandsQuery.SONOS.equals(query.service()) ? sonos : hue;
        return client.getOutcome(COMMANDS + "/" + query.id(), "command").flatMap(OutcomeReader::one);
    }

    private <S, T> Parts<S, T> parts(ServiceClient client, boolean listed, String listPath,
            Function<JsonNode, Read<S>> stateReader, Function<JsonNode, Read<T>> statusReader) {
        CompletableFuture<Read<List<Outcome>>> outcomes = listed
            ? async(() -> client.get(listPath, "commands").flatMap(OutcomeReader::list))
            : CompletableFuture.completedFuture(new Read.Missing<>(CommandsReads.NOT_READ));
        CompletableFuture<Read<JsonNode>> state = async(() -> client.get(STATE, "state"));
        CompletableFuture<Read<Health>> health = async(() -> client.getHealth(HEALTH).flatMap(HealthReader::read));
        return new Parts<>(outcomes, state, health, stateReader, statusReader);
    }

    /** The reads of one service's part of the Commands page, all started and none yet awaited. */
    private record Parts<S, T>(CompletableFuture<Read<List<Outcome>>> outcomes,
            CompletableFuture<Read<JsonNode>> state, CompletableFuture<Read<Health>> health,
            Function<JsonNode, Read<S>> stateReader, Function<JsonNode, Read<T>> statusReader) {

        ServiceCommands<S, T> join() {
            Read<JsonNode> tree = state.join();
            return new ServiceCommands<>(outcomes.join(), tree.flatMap(stateReader::apply),
                tree.flatMap(statusReader::apply), health.join());
        }
    }

    private Read<Health> deckHealth() {
        return deck.map(client -> client.getHealth(HEALTH).flatMap(HealthReader::read))
            .orElseGet(() -> new Read.Missing<>("not configured"));
    }

    private <T> CompletableFuture<T> async(Supplier<T> read) {
        return CompletableFuture.supplyAsync(read, executor);
    }
}
