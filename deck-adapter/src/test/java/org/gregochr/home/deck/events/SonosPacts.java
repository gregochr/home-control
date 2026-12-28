package org.gregochr.home.deck.events;

import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;

/**
 * What the adapter reads from {@code sonos-service}'s event stream, as one pact (STEP-5, 5c): fourteen messages (a
 * snapshot, state changes with pending commands, with a stream title, a favourite, a music item and a pending
 * unmute, a room that
 * has gone, a dropped-stale, a failed and a succeeded command, the household going offline and an occurrence) and the
 * one HTTP answer the adapter acts on, a refused open. The provider
 * states are read by {@code SonosPactVerificationTest} in sonos-service, which makes each message from the service's
 * own state store.
 */
final class SonosPacts {

    static final String PROVIDER = "sonos-service";

    static final String SNAPSHOT = "a snapshot with a playing grouped room and the household";
    static final String PENDING = "a state event for a room with pending volume and grouping";
    static final String STREAM_TITLE = "a state event for a room that plays a stream and has no track";
    static final String FAVOURITE = "a state event for a room that is loaded with a favourite";
    static final String ITEM = "a state event for a room that is loaded with a music item";
    static final String STATION = "a state event for a room that plays a radio station as an item";
    static final String MUTED_PENDING = "a state event for a muted room with a pending unmute";
    static final String RAMPING = "a state event for a room with a ramp";
    static final String NO_RAMP = "a state event for a room with no ramp";
    static final String STALE = "a dropped-stale command event from the deck";
    static final String ROOM_GONE = "a state event for a room that has gone";
    static final String FAILED = "a failed command event from the deck";
    static final String SUCCEEDED = "a succeeded command event from the deck";
    static final String HOUSEHOLD_OFFLINE = "a state event for the household going offline";
    static final String OCCURRENCE = "an occurrence for a catalogue change";
    static final String REFUSED = "a request to follow the events from an address that holds eight streams";

    private static final String PLAYING = "room lounge plays a track in a group with bed1 and the household is "
        + "online";
    private static final String ROOM_RAMPING = "room lounge plays and a ramp runs on it";
    private static final String ROOM_NOT_RAMPING = "room lounge plays and no ramp runs on it";
    private static final String STREAMING = "room lounge plays a stream started through the service";
    private static final String LOADED = "room lounge is loaded with a favourite that its speaker reports "
        + "with other flags";
    private static final String QUEUED = "room lounge is loaded with a music item that its speaker reports";
    private static final String TUNED = "room lounge plays a radio station that its speaker reports";
    private static final String MUTED = "room lounge is muted and can be unmuted";
    private static final String STALE_NEXT = "room lounge plays and its next command is dropped as stale";
    private static final String IDLE = "room lounge is in a group with bed1";
    private static final String HAS_BED1 = "room bed1 is in the household";
    private static final String SPEAKER_STOPS = "room lounge plays and its speaker stops answering while a command "
        + "runs";
    private static final String SPEAKER_ANSWERS = "room lounge plays and its speaker answers commands";
    private static final String HOUSEHOLD_UP = "the household's speakers are reachable";
    private static final String CATALOGUE_KNOWN = "the household's catalogue is known";
    private static final String FULL_ADDRESS = "this address already holds 8 event streams";

    private SonosPacts() {
    }

    /**
     * Writes the interactions of the pact into a builder.
     *
     * @param builder the builder, for the consumer {@code deck-adapter} and the provider {@code sonos-service}
     * @return the pact
     */
    static V4Pact pact(PactBuilder builder) {
        PactBodies.message(builder, SNAPSHOT, PLAYING, PactBodies.snapshot(1, resources -> {
            resources.object("rooms/lounge", room -> room.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("playback", "PLAYING");
                reported.integerType("volume", 20);
                reported.booleanType("fixedVolume", false);
                reported.array("members", members -> members.stringValue("bed1").stringValue("lounge"));
                reported.object("track", track -> {
                    track.stringType("title", "Track A");
                    track.stringType("artist", "Artist A");
                });
            }));
            resources.object("household/home", home -> home.object("reported",
                reported -> reported.booleanValue("online", true)));
        }));
        PactBodies.message(builder, PENDING, IDLE, PactBodies.state(2, "rooms/lounge", data -> {
            data.object("reported", reported -> reported.booleanValue("online", true));
            data.object("desired", desired -> {
                desired.object("volume", volume -> volume.integerType("volume", 35));
                desired.object("grouping", grouping -> grouping.array("members",
                    members -> members.stringValue("bed1").stringValue("lounge")));
            });
        }));
        PactBodies.message(builder, STREAM_TITLE, STREAMING, PactBodies.state(8, "rooms/lounge", data ->
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("playback", "PLAYING");
                reported.stringType("streamTitle", "Stream A");
            })));
        PactBodies.message(builder, FAVOURITE, LOADED, PactBodies.state(10, "rooms/lounge", data ->
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("playback", "PLAYING");
                reported.stringType("favourite", "radio_one");
            })));
        itemMessage(builder);
        stationMessage(builder);
        PactBodies.message(builder, MUTED_PENDING, MUTED, PactBodies.state(11, "rooms/lounge", data -> {
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.booleanValue("muted", true);
            });
            data.object("desired", desired -> desired.object("mute", mute -> mute.booleanValue("muted", false)));
        }));
        rampMessages(builder);
        PactBodies.message(builder, STALE, STALE_NEXT,
            PactBodies.command(9, "rooms/lounge", "set-volume", "dropped_stale", null));
        PactBodies.message(builder, ROOM_GONE, HAS_BED1, PactBodies.stateReporting(3, "rooms/bed1", "gone", true));
        PactBodies.message(builder, FAILED, SPEAKER_STOPS,
            PactBodies.failedCommand(4, "rooms/lounge", "playpause", "device-offline"));
        PactBodies.message(builder, SUCCEEDED, SPEAKER_ANSWERS,
            PactBodies.command(5, "rooms/lounge", "playpause", "succeeded", null));
        PactBodies.message(builder, HOUSEHOLD_OFFLINE, HOUSEHOLD_UP,
            PactBodies.stateReporting(6, "household/home", "online", false));
        PactBodies.message(builder, OCCURRENCE, CATALOGUE_KNOWN, PactBodies.occurrence(7));
        PactBodies.refusal(builder, REFUSED, FULL_ADDRESS);
        return builder.toPact();
    }

    /** A room that names the music item it is loaded with (docs/STEP-12.md section 4). */
    private static void itemMessage(PactBuilder builder) {
        PactBodies.message(builder, ITEM, QUEUED, PactBodies.state(14, "rooms/lounge", data ->
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("playback", "PLAYING");
                reported.object("item", item -> {
                    item.stringValue("provider", "apple-music");
                    item.stringValue("type", "album");
                    item.stringMatcher("id", "[0-9]{1,20}", "1234567890");
                });
            })));
    }

    /** A room that names the radio station it plays (docs/STEP-12B.md section 3), however it was started. */
    private static void stationMessage(PactBuilder builder) {
        PactBodies.message(builder, STATION, TUNED, PactBodies.state(15, "rooms/lounge", data ->
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("playback", "PLAYING");
                reported.object("item", item -> {
                    item.stringValue("provider", "global-player");
                    item.stringValue("type", "station");
                    item.stringMatcher("id", "global_svc_[0-9]{1,6}", "global_svc_374");
                });
            })));
    }

    /** The two states that carry the {@code ramp} member of step 9b1: one with a ramp and one with {@code null}. */
    private static void rampMessages(PactBuilder builder) {
        // STEP-9 2.7: every state carries a ramp member, null when none runs. The deck reads neither; the messages are
        // here so sonos-service verifies its real RampState against them and the consumer test proves the mirror
        // ignores the member. A Sonos ramp has no mirek.
        PactBodies.message(builder, RAMPING, ROOM_RAMPING, PactBodies.state(12, "rooms/lounge", data -> {
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("playback", "PLAYING");
                reported.integerType("volume", 20);
            });
            PactBodies.ramp(data, false, true);
        }));
        PactBodies.message(builder, NO_RAMP, ROOM_NOT_RAMPING, PactBodies.state(13, "rooms/lounge", data -> {
            data.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("playback", "PLAYING");
                reported.integerType("volume", 20);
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
