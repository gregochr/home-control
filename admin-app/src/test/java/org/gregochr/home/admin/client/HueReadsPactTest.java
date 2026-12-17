package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import au.com.dius.pact.consumer.MockServer;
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
import org.gregochr.home.admin.read.HueGroup;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Outcome;
import org.gregochr.home.admin.read.OutcomeReader;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.StateReader;
import org.gregochr.home.admin.read.Unresolved;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What the admin app reads from hue-service (STEP-8, 8a; 8b adds {@code pinned} and {@code unresolved} to the
 * catalogue). The one test writes {@code pacts/} through Pact's mock server and reads both answers through the app's
 * own client and readers; hue-service verifies the file in {@code HueAdminPactTest}.
 */
@Tag("pact")
@ExtendWith(PactConsumerTestExt.class)
class HueReadsPactTest {

    static final String PROVIDER = "hue-service";
    /** A resource the ledger state's commands are sent to. */
    static final String RESOURCE = "rooms/room_1";
    static final String GROUPS_STATE = "room lounge is on with a brightness change pending, zone guest_room shows "
        + "scene guest_room_relax and zone bed_zone has gone";
    static final String CATALOGUE_STATE = "the catalogue pins room lounge, a light makes no key, two scenes make the "
        + "same key, a scene has no group and a pin matches nothing";
    static final String CANCELLED_STATE = "a cancelled ramp command is on record";
    static final String CANCELLED_ID = "00000000-0000-4000-8000-0000000000b1";
    static final String ID = "[0-9a-f]{16}";
    static final String EXAMPLE_ID = "0123456789abcdef";
    static final String PENDING_ID = "00000000-0000-4000-8000-000000000001";

    @Pact(consumer = "admin-app", provider = PROVIDER)
    V4Pact readsPact(PactDslWithProvider builder) {
        return cancelled(ReadsPacts.commands(ReadsPacts.then(ReadsPacts.read(builder,
            "a read of the state of the groups", GROUPS_STATE,
            "/v1/state", ReadsPacts.object(body -> body.object("resources", resources -> {
                resources.object("bridge/home", home -> home.object("reported",
                    reported -> reported.booleanValue("online", true)));
                resources.object("rooms/lounge", room -> {
                    room.object("reported", reported -> {
                        reported.booleanValue("online", true);
                        reported.booleanValue("on", true);
                        reported.decimalType("brightness", 40.0);
                        reported.nullValue("mirek");
                    });
                    room.object("desired", desired -> desired.object("lighting",
                        lighting -> lighting.decimalType("brightness", 60.0)));
                    room.stringType("pendingCommandId", PENDING_ID);
                });
                resources.object("zones/guest_room", zone -> zone.object("reported", reported -> {
                    reported.booleanValue("online", true);
                    reported.stringType("activeScene", "guest_room_relax");
                    reported.integerType("mirek", 300);
                }));
                resources.object("zones/bed_zone", zone -> zone.object("reported", reported -> {
                    reported.booleanValue("online", false);
                    reported.booleanValue("gone", true);
                }));
            }))), "a read of the catalogue", CATALOGUE_STATE, "/v1/catalogue", ReadsPacts.object(body -> {
                body.eachLike("rooms", room -> entry(room, "lounge", "Lounge"));
                body.eachLike("zones", zone -> entry(zone, "guest_room", "Guest Room"));
                body.eachLike("scenes", scene -> {
                    entry(scene, "guest_room_relax", "Relax");
                    scene.stringMatcher("group", "(rooms|zones)/[a-z][a-z0-9_]*", "zones/guest_room");
                    scene.decimalType("level", 50.0);
                });
                body.eachLike("lights", light -> entry(light, "lounge_lamp", "Lounge lamp"));
                body.array("unresolved", unresolved -> {
                    unresolved.object(entry -> unresolved(entry, "lights", "pin-unmatched", "ghost_lamp"));
                    unresolved.object(entry -> unresolved(entry, "lights", "no-key", null));
                    unresolved.object(entry -> unresolved(entry, "scenes", "no-group", null));
                    unresolved.object(entry -> unresolved(entry, "scenes", "collision", null));
                    unresolved.object(entry -> unresolved(entry, "scenes", "collision", null));
                });
            })), RESOURCE, ReadsPacts.LEDGER_STATE, ReadsPacts.FOUND_STATE,
                ReadsPacts.UNKNOWN_STATE)).toPact(V4Pact.class);
    }

    /**
     * A command the service ended {@code cancelled}, as a ramp that was deleted does: the app reads its status, and
     * every status it does not know is passed on as given.
     */
    private static PactDslResponse cancelled(PactDslResponse pact) {
        return pact.given(CANCELLED_STATE).uponReceiving("a read of one cancelled outcome").method("GET")
            .pathFromProviderState("/v1/commands/${" + ReadsPacts.ID_KEY + "}", "/v1/commands/" + CANCELLED_ID)
            .headers("X-Client-Id", ReadsPacts.CLIENT, "Accept", "application/json")
            .willRespondWith().status(200).headers(Map.of("Content-Type", "application/json"))
            .body(ReadsPacts.object(body -> {
                ReadsPacts.outcome(body, CANCELLED_ID, "cancelled");
                body.stringType("finishedAt", "2026-12-12T10:00:02Z");
            }));
    }

    private static void entry(LambdaDslObject entry, String key, String name) {
        entry.stringType("key", key);
        entry.stringType("name", name);
        entry.stringMatcher("id", ID, EXAMPLE_ID);
        entry.booleanType("pinned", true);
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
            assertThat(names.entries()).containsExactly(
                CatalogueEntry.plain("rooms", "lounge", "Lounge", EXAMPLE_ID, true),
                CatalogueEntry.plain("zones", "guest_room", "Guest Room", EXAMPLE_ID, true),
                new CatalogueEntry("scenes", "guest_room_relax", "Relax", EXAMPLE_ID, true, "", null, "",
                    "zones/guest_room", 50.0),
                CatalogueEntry.plain("lights", "lounge_lamp", "Lounge lamp", EXAMPLE_ID, true));
            assertThat(names.unresolved()).containsExactly(
                new Unresolved("lights", EXAMPLE_ID, "pin-unmatched", "ghost_lamp"),
                new Unresolved("lights", EXAMPLE_ID, "no-key", ""),
                new Unresolved("scenes", EXAMPLE_ID, "no-group", ""),
                new Unresolved("scenes", EXAMPLE_ID, "collision", ""),
                new Unresolved("scenes", EXAMPLE_ID, "collision", ""));
            ReadsPacts.assertCommandsRead(client, RESOURCE);
            Outcome cancelled = ((Read.Got<Outcome>) client.get("/v1/commands/" + CANCELLED_ID, "command")
                .flatMap(OutcomeReader::one)).value();
            assertThat(cancelled.commandId()).isEqualTo(CANCELLED_ID);
            assertThat(cancelled.status()).isEqualTo("cancelled");
            assertThat(cancelled.finishedAt()).isEqualTo("2026-12-12T10:00:02Z");
        }
    }

    private static HueGroup group(HueState state, String key) {
        return state.groups().stream().filter(group -> group.key().equals(key)).findFirst().orElseThrow();
    }
}
