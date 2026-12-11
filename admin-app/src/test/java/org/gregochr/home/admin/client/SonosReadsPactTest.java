package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit.MockServerConfig;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueReader;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosRoom;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.StateReader;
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
    static final String ROOMS_STATE = "room lounge plays in a group with bed1, room guest_room sleeps and room study "
        + "has gone";
    static final String CATALOGUE_STATE = "the household's catalogue is known";

    @Pact(consumer = "admin-app", provider = PROVIDER)
    V4Pact readsPact(PactDslWithProvider builder) {
        return ReadsPacts.then(ReadsPacts.read(builder, "a read of the state of the rooms", ROOMS_STATE, "/v1/state",
            ReadsPacts.object(body -> body.object("resources", resources -> {
                resources.object("household/home", home -> home.object("reported",
                    reported -> reported.booleanValue("online", true)));
                resources.object("rooms/lounge", room -> room.object("reported", reported -> {
                    reported.booleanValue("online", true);
                    reported.booleanValue("apiDisabled", false);
                    reported.stringType("coordinator", "lounge");
                    reported.array("members", members -> members.stringType("bed1").stringType("lounge"));
                    reported.integerType("volume", 18);
                    reported.booleanType("muted", false);
                    reported.booleanType("fixedVolume", false);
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
            }))), "a read of the catalogue", CATALOGUE_STATE, "/v1/catalogue", ReadsPacts.object(body -> {
                body.eachLike("rooms", room -> {
                    room.stringType("key", "lounge");
                    room.stringType("name", "Lounge");
                });
                body.eachLike("favourites", favourite -> {
                    favourite.stringType("key", "radio_one");
                    favourite.stringType("name", "Radio One");
                });
            })).toPact(V4Pact.class);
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
            SonosRoom sleeper = room(got, "guest_room");
            assertThat(sleeper.online()).isFalse();
            assertThat(sleeper.gone()).isFalse();
            assertThat(sleeper.members()).isEmpty();
            assertThat(room(got, "study").gone()).isTrue();
            Catalogue names = ((Read.Got<Catalogue>) catalogue).value();
            assertThat(names.nameOf("rooms", "lounge")).isEqualTo("Lounge");
            assertThat(names.nameOf("favourites", "radio_one")).isEqualTo("Radio One");
        }
    }

    private static SonosRoom room(SonosState state, String key) {
        return state.rooms().stream().filter(room -> room.key().equals(key)).findFirst().orElseThrow();
    }
}
