package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.DslPart;
import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.PactDslResponse;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit.MockServerConfig;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueEntry;
import org.gregochr.home.admin.read.CatalogueReader;
import org.gregochr.home.admin.read.Household;
import org.gregochr.home.admin.read.Outcome;
import org.gregochr.home.admin.read.OutcomeReader;
import org.gregochr.home.admin.read.MusicReader;
import org.gregochr.home.admin.read.MusicStation;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosRoom;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.StateReader;
import org.gregochr.home.admin.read.Unresolved;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What the admin app reads from sonos-service (STEP-8, 8a). The one test writes {@code pacts/} through Pact's mock
 * server and reads both answers through the app's own client and readers; sonos-service verifies the file in
 * {@code SonosAdminPactTest}.
 */
@Tag("pact")
@ExtendWith(PactConsumerTestExt.class)
class SonosReadsPactTest {

    static final String PROVIDER = "sonos-service";
    /** A resource the ledger state's commands are sent to. */
    static final String RESOURCE = "rooms/lounge";
    static final String ROOMS_STATE = "room lounge plays favourite radio_one in a group with bed1 with a volume change "
        + "pending, room kitchen plays a stream, room guest_room sleeps and room study has gone";
    static final String PENDING_ID = "00000000-0000-4000-8000-000000000001";
    static final String CATALOGUE_STATE = "the catalogue pins a room and a favourite, two rooms make the same key, a "
        + "room and a favourite make none, a pin and a room setting match nothing, and two households are found";
    static final String STATION_STATE = "a favourite names a Global Player station";
    static final String CANCELLED_STATE = "a cancelled ramp command is on record";
    static final String CANCELLED_ID = "00000000-0000-4000-8000-0000000000b1";
    static final String CANCELLED_BY_ID = "00000000-0000-4000-8000-0000000000b2";
    static final String ID = "[0-9a-f]{16}";
    static final String EXAMPLE_ID = "0123456789abcdef";

    @Pact(consumer = "admin-app", provider = PROVIDER)
    V4Pact readsPact(PactDslWithProvider builder) {
        return cancelled(ArtPacts.add(ReadsPacts.commands(ReadsPacts.then(ReadsPacts.read(builder,
            "a read of the state of the rooms", ROOMS_STATE, "/v1/state",
            ReadsPacts.object(body -> body.object("resources", resources -> {
                resources.object("household/home", home -> home.object("reported",
                    reported -> reported.booleanValue("online", true)));
                resources.object("rooms/lounge", room -> {
                    room.object("reported", reported -> {
                        reported.booleanValue("online", true);
                        reported.booleanValue("apiDisabled", false);
                        reported.stringType("coordinator", "lounge");
                        reported.array("members", members -> members.stringType("bed1").stringType("lounge"));
                        reported.stringType("playback", "PLAYING");
                        reported.integerType("volume", 18);
                        reported.booleanType("muted", false);
                        reported.booleanType("fixedVolume", false);
                        reported.object("track", track -> {
                            track.stringType("title", "Track A");
                            track.stringType("artist", "Artist A");
                        });
                        reported.stringType("source", "radio");
                        reported.stringType("favourite", "radio_one");
                        reported.stringMatcher("art", ID, EXAMPLE_ID);
                    });
                    room.object("desired", desired -> desired.object("volume",
                        volume -> volume.integerType("volume", 35)));
                    room.stringType("pendingCommandId", PENDING_ID);
                });
                resources.object("rooms/kitchen", room -> room.object("reported", reported -> {
                    reported.booleanValue("online", true);
                    reported.stringType("coordinator", "kitchen");
                    reported.array("members", members -> members.stringType("kitchen"));
                    reported.stringType("playback", "PLAYING");
                    reported.stringType("source", "stream");
                    reported.stringType("streamTitle", "Stream A");
                }));
                resources.object("rooms/guest_room", room -> room.object("reported", reported -> {
                    reported.booleanValue("online", false);
                    reported.booleanValue("apiDisabled", false);
                    reported.array("members", members -> { });
                }));
                resources.object("rooms/study", room -> room.object("reported", reported -> {
                    reported.booleanValue("online", false);
                    reported.booleanValue("gone", true);
                }));
            }))), "a read of the catalogue", CATALOGUE_STATE, "/v1/catalogue", catalogue()), RESOURCE,
            ReadsPacts.LEDGER_STATE, ReadsPacts.FOUND_STATE, ReadsPacts.UNKNOWN_STATE))).toPact(V4Pact.class);
    }

    /** The Music page reads the stations from the favourites of the catalogue. */
    @Pact(consumer = "admin-app", provider = PROVIDER)
    V4Pact stationsPact(PactDslWithProvider builder) {
        return ReadsPacts.read(builder, "a read of the catalogue for its stations", STATION_STATE, "/v1/catalogue",
            ReadsPacts.object(body -> body.array("favourites", favourites -> favourites.object(favourite -> {
                favourite.stringType("name", "Calm");
                favourite.object("item", item -> {
                    item.stringValue("provider", "global-player");
                    item.stringValue("type", "station");
                    item.stringMatcher("id", "global_svc_[0-9]{1,6}", "global_svc_374");
                });
            })))).toPact(V4Pact.class);
    }

    @Test
    @PactTestFor(providerName = PROVIDER, pactMethod = "stationsPact", pactVersion = PactSpecVersion.V4)
    @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
    void theAppReadsTheStationsFromTheCatalogue(MockServer server) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            ServiceClient client = ReadsPacts.client(executor, URI.create(server.getUrl()), "sonos");

            Read<List<MusicStation>> stations =
                client.get("/v1/catalogue", "catalogue").flatMap(MusicReader::stations);

            assertThat(stations).isEqualTo(new Read.Got<>(List.of(new MusicStation("global_svc_374", "Calm"))));
        }
    }

    /**
     * A command the service ended {@code cancelled}, as a ramp that a pause stopped does, with the reason and the
     * command that did it: the app reads its status, and every status it does not know is passed on as given.
     */
    private static PactDslResponse cancelled(PactDslResponse pact) {
        return pact.given(CANCELLED_STATE).uponReceiving("a read of one cancelled outcome").method("GET")
            .pathFromProviderState("/v1/commands/${" + ReadsPacts.ID_KEY + "}", "/v1/commands/" + CANCELLED_ID)
            .headers("X-Client-Id", ReadsPacts.CLIENT, "Accept", "application/json")
            .willRespondWith().status(200).headers(Map.of("Content-Type", "application/json"))
            .body(ReadsPacts.object(body -> {
                ReadsPacts.outcome(body, CANCELLED_ID, "cancelled");
                body.stringType("finishedAt", "2026-12-12T10:00:02Z");
                body.stringValue("cancelReason", "paused");
                body.uuid("byCommandId", java.util.UUID.fromString(CANCELLED_BY_ID));
            }));
    }

    private static DslPart catalogue() {
        return ReadsPacts.object(body -> {
            body.array("rooms", rooms -> {
                rooms.object(room -> entry(room, "bed1", "Bed1", true));
                rooms.object(room -> entry(room, "lounge", "Lounge", false));
            });
            body.array("favourites", favourites -> favourites.object(favourite -> {
                entry(favourite, "radio_one", "Radio One", true);
                favourite.stringType("type", "radio");
                favourite.booleanType("playable", true);
                favourite.stringMatcher("art", ID, EXAMPLE_ID);
            }));
            body.array("households", households -> {
                households.object(household -> {
                    household.stringMatcher("id", ID, EXAMPLE_ID);
                    household.integerType("players", 5);
                    household.booleanValue("chosen", true);
                });
                households.object(household -> {
                    household.stringMatcher("id", ID, EXAMPLE_ID);
                    household.booleanValue("chosen", false);
                });
            });
            body.array("unresolved", unresolved -> {
                unresolved.object(entry -> unresolved(entry, "favourites", "no-key", null));
                unresolved.object(entry -> {
                    entry.stringValue("kind", "max-volume-per-room");
                    entry.stringValue("reason", "no-room");
                    entry.stringValue("key", "ghost_room");
                });
                unresolved.object(entry -> unresolved(entry, "rooms", "pin-unmatched", "attic"));
                unresolved.object(entry -> unresolved(entry, "rooms", "collision", null));
                unresolved.object(entry -> unresolved(entry, "rooms", "collision", null));
                unresolved.object(entry -> unresolved(entry, "rooms", "no-key", null));
            });
        });
    }

    private static void entry(LambdaDslObject entry, String key, String name, boolean pinned) {
        entry.stringValue("key", key);
        entry.stringType("name", name);
        entry.stringMatcher("id", ID, EXAMPLE_ID);
        entry.booleanValue("pinned", pinned);
    }

    private static void unresolved(LambdaDslObject entry, String kind, String reason, String key) {
        entry.stringValue("kind", kind);
        entry.stringMatcher("id", ID, EXAMPLE_ID);
        entry.stringValue("reason", reason);
        if (key != null) {
            entry.stringValue("key", key);
        }
    }

    @Test
    @PactTestFor(providerName = PROVIDER, pactMethod = "readsPact", pactVersion = PactSpecVersion.V4)
    @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
    void theAppReadsTheRoomsAndTheCatalogueItAsksFor(MockServer server) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            ServiceClient client = ReadsPacts.client(executor, URI.create(server.getUrl()), "sonos");

            Read<SonosState> state = client.get("/v1/state", "state").flatMap(StateReader::sonos);
            Read<Catalogue> catalogue = client.get("/v1/catalogue", "catalogue").flatMap(CatalogueReader::sonos);

            SonosState got = ((Read.Got<SonosState>) state).value();
            assertThat(got.home().online()).isTrue();
            SonosRoom lounge = room(got, "lounge");
            assertThat(lounge.online()).isTrue();
            assertThat(lounge.members()).containsExactly("bed1", "lounge");
            assertThat(lounge.volume()).isEqualTo(18);
            assertThat(lounge.playback()).isEqualTo("PLAYING");
            assertThat(lounge.title()).isEqualTo("Track A");
            assertThat(lounge.artist()).isEqualTo("Artist A");
            assertThat(lounge.source()).isEqualTo("radio");
            assertThat(lounge.favourite()).isEqualTo("radio_one");
            assertThat(lounge.art()).isEqualTo(EXAMPLE_ID);
            assertThat(lounge.desiredPresent()).isTrue();
            assertThat(lounge.desiredVolume()).isEqualTo(35);
            assertThat(lounge.pendingCommandId()).isEqualTo(PENDING_ID);
            SonosRoom kitchen = room(got, "kitchen");
            assertThat(kitchen.streamTitle()).isEqualTo("Stream A");
            assertThat(kitchen.source()).isEqualTo("stream");
            assertThat(kitchen.title()).isNull();
            SonosRoom sleeper = room(got, "guest_room");
            assertThat(sleeper.online()).isFalse();
            assertThat(sleeper.gone()).isFalse();
            assertThat(sleeper.members()).isEmpty();
            assertThat(room(got, "study").gone()).isTrue();
            Catalogue names = ((Read.Got<Catalogue>) catalogue).value();
            assertThat(names.nameOf("rooms", "lounge")).isEqualTo("Lounge");
            assertThat(names.nameOf("favourites", "radio_one")).isEqualTo("Radio One");
            assertThat(names.entries()).containsExactly(
                CatalogueEntry.plain("rooms", "bed1", "Bed1", EXAMPLE_ID, true),
                CatalogueEntry.plain("rooms", "lounge", "Lounge", EXAMPLE_ID, false),
                new CatalogueEntry("favourites", "radio_one", "Radio One", EXAMPLE_ID, true, "radio", true, EXAMPLE_ID,
                    "", null));
            assertThat(names.unresolved()).containsExactly(
                new Unresolved("favourites", EXAMPLE_ID, "no-key", ""),
                new Unresolved("max-volume-per-room", "", "no-room", "ghost_room"),
                new Unresolved("rooms", EXAMPLE_ID, "pin-unmatched", "attic"),
                new Unresolved("rooms", EXAMPLE_ID, "collision", ""),
                new Unresolved("rooms", EXAMPLE_ID, "collision", ""),
                new Unresolved("rooms", EXAMPLE_ID, "no-key", ""));
            assertThat(names.households()).containsExactly(new Household(EXAMPLE_ID, 5, true),
                new Household(EXAMPLE_ID, null, false));
            ReadsPacts.assertCommandsRead(client, RESOURCE);
            Outcome cancelled = ((Read.Got<Outcome>) client.get("/v1/commands/" + CANCELLED_ID, "command")
                .flatMap(OutcomeReader::one)).value();
            assertThat(cancelled.commandId()).isEqualTo(CANCELLED_ID);
            assertThat(cancelled.status()).isEqualTo("cancelled");
            assertThat(cancelled.finishedAt()).isEqualTo("2026-12-12T10:00:02Z");
            ArtPacts.assertRead(server, executor);
        }
    }

    private static SonosRoom room(SonosState state, String key) {
        return state.rooms().stream().filter(room -> room.key().equals(key)).findFirst().orElseThrow();
    }
}
