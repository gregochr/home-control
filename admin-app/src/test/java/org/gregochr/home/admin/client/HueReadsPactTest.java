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
import org.gregochr.home.admin.read.HueGroup;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.StateReader;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What the admin app reads from hue-service (STEP-8, 8a). The one test writes {@code pacts/} through Pact's mock
 * server and reads both answers through the app's own client and readers; hue-service verifies the file in
 * {@code HueAdminPactTest}.
 */
@Tag("pact")
@ExtendWith(PactConsumerTestExt.class)
class HueReadsPactTest {

    static final String PROVIDER = "hue-service";
    /** A resource the ledger state's commands are sent to. */
    static final String RESOURCE = "rooms/room_1";
    static final String GROUPS_STATE = "room lounge is on with a brightness change pending, zone guest_room shows "
        + "scene guest_room_relax and zone bed_zone has gone";
    static final String CATALOGUE_STATE = "the bridge's catalogue is known";
    static final String PENDING_ID = "00000000-0000-4000-8000-000000000001";

    @Pact(consumer = "admin-app", provider = PROVIDER)
    V4Pact readsPact(PactDslWithProvider builder) {
        return ReadsPacts.commands(ReadsPacts.then(ReadsPacts.read(builder,
            "a read of the state of the groups", GROUPS_STATE,
            "/v1/state", ReadsPacts.object(body -> body.object("resources", resources -> {
                resources.object("bridge/home", home -> home.object("reported",
                    reported -> reported.booleanValue("online", true)));
                resources.object("rooms/lounge", room -> {
                    room.object("reported", reported -> {
                        reported.booleanValue("online", true);
                        reported.booleanValue("on", true);
                        reported.decimalType("brightness", 40.0);
                    });
                    room.object("desired", desired -> desired.object("lighting",
                        lighting -> lighting.decimalType("brightness", 60.0)));
                    room.stringType("pendingCommandId", PENDING_ID);
                });
                resources.object("zones/guest_room", zone -> zone.object("reported", reported -> {
                    reported.booleanValue("online", true);
                    reported.stringType("activeScene", "guest_room_relax");
                }));
                resources.object("zones/bed_zone", zone -> zone.object("reported", reported -> {
                    reported.booleanValue("online", false);
                    reported.booleanValue("gone", true);
                }));
            }))), "a read of the catalogue", CATALOGUE_STATE, "/v1/catalogue", ReadsPacts.object(body -> {
                body.eachLike("rooms", room -> {
                    room.stringType("key", "lounge");
                    room.stringType("name", "Lounge");
                });
                body.eachLike("zones", zone -> {
                    zone.stringType("key", "guest_room");
                    zone.stringType("name", "Guest Room");
                });
                body.eachLike("scenes", scene -> {
                    scene.stringType("key", "guest_room_relax");
                    scene.stringType("name", "Relax");
                });
            })), RESOURCE, ReadsPacts.LEDGER_STATE, ReadsPacts.FOUND_STATE,
                ReadsPacts.UNKNOWN_STATE).toPact(V4Pact.class);
    }

    @Test
    @PactTestFor(providerName = PROVIDER, pactMethod = "readsPact", pactVersion = PactSpecVersion.V4)
    @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
    void theAppReadsTheGroupsAndTheCatalogueItAsksFor(MockServer server) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            ServiceClient client = ReadsPacts.client(executor, URI.create(server.getUrl()), "hue");

            Read<HueState> state = client.get("/v1/state", "state").flatMap(StateReader::hue);
            Read<Catalogue> catalogue = client.get("/v1/catalogue", "catalogue").flatMap(CatalogueReader::hue);

            HueState got = ((Read.Got<HueState>) state).value();
            assertThat(got.home().online()).isTrue();
            HueGroup lounge = group(got, "lounge");
            assertThat(lounge.kind()).isEqualTo("rooms");
            assertThat(lounge.on()).isTrue();
            assertThat(lounge.brightness()).isEqualTo(40.0);
            assertThat(lounge.activeScene()).isNull();
            assertThat(lounge.desiredPresent()).isTrue();
            assertThat(lounge.desiredBrightness()).isEqualTo(60.0);
            assertThat(lounge.pendingCommandId()).isEqualTo(PENDING_ID);
            assertThat(group(got, "guest_room").activeScene()).isEqualTo("guest_room_relax");
            HueGroup gone = group(got, "bed_zone");
            assertThat(gone.kind()).isEqualTo("zones");
            assertThat(gone.gone()).isTrue();
            Catalogue names = ((Read.Got<Catalogue>) catalogue).value();
            assertThat(names.nameOf("rooms", "lounge")).isEqualTo("Lounge");
            assertThat(names.nameOf("zones", "guest_room")).isEqualTo("Guest Room");
            assertThat(names.nameOf("scenes", "guest_room_relax")).isEqualTo("Relax");
            ReadsPacts.assertCommandsRead(client, RESOURCE);
        }
    }

    private static HueGroup group(HueState state, String key) {
        return state.groups().stream().filter(group -> group.key().equals(key)).findFirst().orElseThrow();
    }
}
