package org.gregochr.home.deck.events;

import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.consumer.dsl.PactDslJsonRootValue;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;

/**
 * What the adapter reads from {@code hue-service}'s event stream, as one pact (STEP-5, 5c): twelve messages, one for
 * each shape of event the decoder reads (a snapshot, each kind of state change, a failed and a succeeded command, the
 * bridge going offline and an occurrence) and the one HTTP answer the adapter acts on, a refused open. The provider
 * states are read by {@code HuePactVerificationTest} in hue-service, which makes each message from the service's own
 * state store.
 */
final class HuePacts {

    static final String PROVIDER = "hue-service";

    static final String SNAPSHOT = "a snapshot with a lit room, a zone showing a scene and the bridge";
    static final String PENDING = "a state event for a room with a pending lighting change";
    static final String RECALL_PENDING = "a state event for a zone with a pending scene recall";
    static final String BRIGHTNESS_PENDING = "a state event for a room with a pending brightness change";
    static final String RAMPING = "a state event for a room with a ramp";
    static final String NO_RAMP = "a state event for a room with no ramp";
    static final String MIREK_PENDING = "a state event for a room with a pending colour temperature change";
    static final String STALE = "a dropped-stale command event from the deck";
    static final String ZONE_GONE = "a state event for a zone that has gone";
    static final String FAILED = "a failed command event from the deck";
    static final String SUCCEEDED = "a succeeded command event from the deck";
    static final String BRIDGE_OFFLINE = "a state event for the bridge going offline";
    static final String OCCURRENCE = "an occurrence for a catalogue change";
    static final String UNTRIED = "a state event for a bridge the service has not yet tried";
    static final String REFUSED = "a request to follow the events from an address that holds eight streams";

    private static final String LIT = "room lounge is on, zone guest_room shows scene guest_room_relax and the "
        + "bridge is online";
    private static final String ROOM_RAMPING = "room lounge is on and a ramp runs on it";
    private static final String ROOM_NOT_RAMPING = "room lounge is on and no ramp runs on it";
    private static final String ZONE_RECALL = "zone guest_room has a scene guest_room_relax";
    private static final String STALE_NEXT = "room lounge is on the bridge and its next command is dropped as stale";
    private static final String ROOM_OFF = "room lounge is off";
    private static final String ZONE_THERE = "zone guest_room is on the bridge";
    private static final String BRIDGE_STOPS = "room lounge is on the bridge and the bridge stops answering while "
        + "a command runs";
    private static final String BRIDGE_ANSWERS = "room lounge is on the bridge and the bridge answers commands";
    private static final String BRIDGE_UP = "the bridge is reachable";
    private static final String NOT_TRIED = "nothing has been heard from the bridge yet";
    private static final String CATALOGUE_KNOWN = "the bridge's catalogue is known";
    private static final String FULL_ADDRESS = "this address already holds 8 event streams";

    private HuePacts() {
    }

    /**
     * Writes the interactions of the pact into a builder.
     *
     * @param builder the builder, for the consumer {@code deck-adapter} and the provider {@code hue-service}
     * @return the pact
     */
    static V4Pact pact(PactBuilder builder) {
        PactBodies.message(builder, SNAPSHOT, LIT, PactBodies.snapshot(1, resources -> {
            resources.object("rooms/lounge", room -> room.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.booleanValue("on", true);
                reported.numberType("brightness", 40.0);
                // No lit light of the room shows a colour temperature, so the service reports a null mirek.
                reported.nullValue("mirek");
            }));
            resources.object("zones/guest_room", zone -> zone.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("activeScene", "guest_room_relax");
                reported.integerType("mirek", 300);
            }));
            resources.object("bridge/home", home -> home.object("reported",
                reported -> reported.booleanValue("online", true)));
        }));
        PactBodies.message(builder, PENDING, ROOM_OFF, PactBodies.state(2, "rooms/lounge", data -> {
            data.object("reported", reported -> reported.booleanValue("online", true));
            data.object("desired", desired -> desired.object("lighting",
                lighting -> lighting.booleanValue("on", true)));
        }));
        PactBodies.message(builder, RECALL_PENDING, ZONE_RECALL, PactBodies.state(8, "zones/guest_room", data -> {
            data.object("reported", reported -> reported.booleanValue("online", true));
            data.object("desired", desired -> desired.object("lighting",
                lighting -> lighting.stringValue("activeScene", "guest_room_relax")));
        }));
        // A manual change has no activeScene: the deck reads "desired.lighting without activeScene" as "a manual
        // change cleared the scene". Pact cannot say a member is absent, so the consumer test asserts the decoded
        // view and HuePactVerificationTest asserts the service's bytes have none.
        PactBodies.message(builder, BRIGHTNESS_PENDING, ROOM_OFF, PactBodies.state(9, "rooms/lounge", data -> {
            data.object("reported", reported -> reported.booleanValue("online", true));
            data.object("desired", desired -> desired.object("lighting",
                lighting -> lighting.numberType("brightness", 60.0)));
        }));
        // The deck does not use mirek; the message is here so hue-service's provider verification proves the service
        // emits desired.lighting.mirek as an integer (STEP-9 2.6, D23).
        PactBodies.message(builder, MIREK_PENDING, ROOM_OFF, PactBodies.state(11, "rooms/lounge", data -> {
            data.object("reported", reported -> reported.booleanValue("online", true));
            data.object("desired", desired -> desired.object("lighting", lighting -> {
                lighting.booleanValue("on", true);
                lighting.integerType("mirek", 300);
            }));
        }));
        rampMessages(builder);
        PactBodies.message(builder, STALE, STALE_NEXT,
            PactBodies.command(10, "rooms/lounge", "toggle", "dropped_stale", null));
        PactBodies.message(builder, ZONE_GONE, ZONE_THERE,
            PactBodies.stateReporting(3, "zones/guest_room", "gone", true));
        PactBodies.message(builder, FAILED, BRIDGE_STOPS,
            PactBodies.failedCommand(4, "rooms/lounge", "toggle", "device-offline"));
        PactBodies.message(builder, SUCCEEDED, BRIDGE_ANSWERS,
            PactBodies.command(5, "rooms/lounge", "toggle", "succeeded", null));
        PactBodies.message(builder, BRIDGE_OFFLINE, BRIDGE_UP,
            PactBodies.stateReporting(6, "bridge/home", "online", false));
        PactBodies.message(builder, OCCURRENCE, CATALOGUE_KNOWN, PactBodies.occurrence(7));
        untried(builder);
        PactBodies.refusal(builder, REFUSED, FULL_ADDRESS);
        return builder.toPact();
    }

    /** ADR-0045: the adapter reads no "unknown"; it is here so that the service's real one is verified against it. */
    private static void untried(PactBuilder builder) {
        PactBodies.message(builder, UNTRIED, NOT_TRIED, PactBodies.state(8, "bridge/home",
            data -> data.object("reported", reported -> {
                reported.booleanValue("online", false);
                reported.minArrayLike("unknown", 1,
                    PactDslJsonRootValue.stringMatcher("id|online|tlsFailed|keyRejected|on|unresolved", "online"), 1);
            })));
    }

    /** The two states that carry the {@code ramp} member of step 9b1: one with a ramp and one with {@code null}. */
    private static void rampMessages(PactBuilder builder) {
        // STEP-9 2.7: every state carries a ramp member, null when none runs. The deck reads neither; the messages are
        // here so hue-service verifies its real RampState against them and the consumer test proves the mirror
        // ignores the member.
        PactBodies.message(builder, RAMPING, ROOM_RAMPING, PactBodies.state(12, "rooms/lounge", data -> {
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.booleanValue("on", true);
                reported.numberType("brightness", 40.0);
            });
            PactBodies.ramp(data, true, false);
        }));
        PactBodies.message(builder, NO_RAMP, ROOM_NOT_RAMPING, PactBodies.state(13, "rooms/lounge", data -> {
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.booleanValue("on", true);
                reported.numberType("brightness", 40.0);
            });
            PactBodies.noRamp(data);
        }));
    }

    /**
     * Builds the pact again, for a test that reads the messages without running the mock server.
     *
     * @return the pact
     */
    static V4Pact built() {
        return pact(new PactBuilder("deck-adapter", PROVIDER, PactSpecVersion.V4));
    }
}
