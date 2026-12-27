package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.deck.testing.Envelopes;
import org.gregochr.home.deck.testing.Envelopes.Cmd;
import org.junit.jupiter.api.Test;

/** The tolerant reader: every field of every view, from envelopes in the services' real shapes. */
class EnvelopeDecoderTest {

    private static final String RUN = "run1";
    private final EnvelopeDecoder hue = new EnvelopeDecoder(ServiceName.HUE);
    private final EnvelopeDecoder sonos = new EnvelopeDecoder(ServiceName.SONOS);

    private HueGroupView hueGroup(String reported, String desired) {
        Envelope envelope = hue.decode(Envelopes.state("hue", RUN, 5, "rooms/lounge", reported, desired))
            .orElseThrow();
        return (HueGroupView) ((Envelope.Change) envelope).view();
    }

    private SonosRoomView sonosRoom(String reported, String desired) {
        Envelope envelope = sonos.decode(Envelopes.state("sonos", RUN, 5, "rooms/lounge", reported, desired))
            .orElseThrow();
        return (SonosRoomView) ((Envelope.Change) envelope).view();
    }

    @Test
    void aHueGroupReadsEveryReportedAndDesiredField() {
        HueGroupView view = hueGroup(Envelopes.HUE_LIT,
            "{\"lighting\":{\"on\":false,\"brightness\":10.5,\"activeScene\":\"lounge_movie\"}}");

        assertThat(view).isEqualTo(new HueGroupView(true, false, true, 80.0, "lounge_relax", false, 10.5,
            "lounge_movie", true));
    }

    @Test
    void desiredLightingAbsentAndDesiredLightingWithoutASceneAreDifferent() {
        HueGroupView absent = hueGroup(Envelopes.HUE_LIT, "null");
        HueGroupView cleared = hueGroup(Envelopes.HUE_LIT, "{\"lighting\":{\"on\":true}}");
        HueGroupView otherFamily = hueGroup(Envelopes.HUE_LIT, "{\"volume\":{\"volume\":3}}");

        assertThat(absent.desiredLighting()).isFalse();
        assertThat(cleared.desiredLighting()).isTrue();
        assertThat(cleared.desiredActiveScene()).isNull();
        assertThat(cleared.desiredOn()).isTrue();
        assertThat(otherFamily.desiredLighting()).isFalse();
    }

    @Test
    void goneIsTrueOnlyWhenTheServiceSaysSo() {
        assertThat(hueGroup("{\"online\":false,\"gone\":true}", "null").gone()).isTrue();
        assertThat(hueGroup("{\"online\":false,\"gone\":false}", "null").gone()).isFalse();
        assertThat(hueGroup("{\"online\":false,\"gone\":\"true\"}", "null").gone()).isFalse();
        assertThat(hueGroup("{\"online\":false}", "null").gone()).isFalse();
        assertThat(hueGroup("{\"online\":false,\"gone\":true}", "null").online()).isFalse();
    }

    @Test
    void aNullReportedStateIsAllUnknownAndNotAnUnexpectedShape() {
        Envelope.Change change = (Envelope.Change) hue.decode(Envelopes.state("hue", RUN, 5, "rooms/lounge", "null",
            "null")).orElseThrow();

        assertThat(change.view()).isEqualTo(HueGroupView.UNKNOWN);
        assertThat(change.unexpectedShape()).isFalse();
    }

    @Test
    void aReportedStateOfTheWrongShapeIsUnknownAndFlagged() {
        Envelope.Change change = (Envelope.Change) hue.decode(Envelopes.state("hue", RUN, 5, "rooms/lounge",
            "\"surprise\"", "null")).orElseThrow();

        assertThat(change.view()).isEqualTo(HueGroupView.UNKNOWN);
        assertThat(change.unexpectedShape()).isTrue();
    }

    @Test
    void aFieldOfTheWrongTypeIsUnknownButItsNeighboursStay() {
        HueGroupView view = hueGroup("{\"online\":\"yes\",\"on\":true,\"brightness\":\"bright\","
            + "\"activeScene\":7}", "null");

        assertThat(view.online()).isNull();
        assertThat(view.reportedOn()).isTrue();
        assertThat(view.reportedBrightness()).isNull();
        assertThat(view.reportedActiveScene()).isNull();
    }

    @Test
    void theHomeResourcesReadOnline() {
        Envelope.Change bridge = (Envelope.Change) hue.decode(Envelopes.state("hue", RUN, 5, "bridge/home",
            Envelopes.HUE_HOME, "null")).orElseThrow();
        Envelope.Change household = (Envelope.Change) sonos.decode(Envelopes.state("sonos", RUN, 5,
            "household/home", Envelopes.SONOS_HOME, "null")).orElseThrow();
        Envelope.Change offline = (Envelope.Change) sonos.decode(Envelopes.state("sonos", RUN, 5,
            "household/home", "{\"online\":false}", "null")).orElseThrow();

        assertThat(bridge.view()).isEqualTo(new HueHomeView(true));
        assertThat(household.view()).isEqualTo(new SonosHomeView(true));
        assertThat(offline.view()).isEqualTo(new SonosHomeView(false));
    }

    @Test
    void numbersAreReadOnlyFromNumbers() {
        for (String notANumber : new String[] {"\"30\"", "true", "null", "[30]", "{\"v\":30}"}) {
            assertThat(sonosRoom("{\"volume\":" + notANumber + "}", "null").reportedVolume())
                .as("volume " + notANumber).isNull();
            assertThat(hueGroup("{\"brightness\":" + notANumber + "}", "null").reportedBrightness())
                .as("brightness " + notANumber).isNull();
        }
        assertThat(sonosRoom("{\"volume\":30}", "null").reportedVolume()).isEqualTo(30);
        assertThat(hueGroup("{\"brightness\":30}", "null").reportedBrightness()).isEqualTo(30.0);
        assertThat(hueGroup("{\"brightness\":30.5}", "null").reportedBrightness()).isEqualTo(30.5);
    }

    @Test
    void onlyTheReportedOnlineDecidesWhetherAStatusResourceIsOnline() {
        Envelope.Change refused = (Envelope.Change) sonos.decode(Envelopes.state("sonos", RUN, 5,
            "household/home", "{\"online\":false,\"apiDisabled\":true}", "null")).orElseThrow();
        Envelope.Change diagnosticOnly = (Envelope.Change) sonos.decode(Envelopes.state("sonos", RUN, 5,
            "household/home", "{\"online\":true,\"apiDisabled\":true}", "null")).orElseThrow();
        Envelope.Change unknown = (Envelope.Change) sonos.decode(Envelopes.state("sonos", RUN, 5,
            "household/home", "{\"apiDisabled\":true}", "null")).orElseThrow();
        Envelope.Change hueFlags = (Envelope.Change) hue.decode(Envelopes.state("hue", RUN, 5, "bridge/home",
            "{\"online\":true,\"tlsFailed\":true,\"keyRejected\":true}", "null")).orElseThrow();

        assertThat(refused.view()).isEqualTo(new SonosHomeView(false));
        assertThat(diagnosticOnly.view()).isEqualTo(new SonosHomeView(true));
        assertThat(unknown.view()).isEqualTo(SonosHomeView.UNKNOWN);
        assertThat(hueFlags.view()).isEqualTo(new HueHomeView(true));
    }

    @Test
    void aSonosRoomWhoseSpeakerRefusesTheServiceArrivesOfflineWithoutAnySpecialCase() {
        assertThat(sonosRoom("{\"online\":false,\"apiDisabled\":true}", "null").online()).isFalse();
        assertThat(sonosRoom("{\"online\":true,\"apiDisabled\":true}", "null").online()).isTrue();
        assertThat(sonosRoom("{\"online\":true,\"apiDisabled\":false}", "null").online()).isTrue();
    }

    @Test
    void aRoomKeyedHomeIsARoomAndNotTheStatusResource() {
        Envelope.Change room = (Envelope.Change) sonos.decode(Envelopes.state("sonos", RUN, 5, "rooms/home",
            "{\"online\":true}", "null")).orElseThrow();
        Envelope.Change hueRoom = (Envelope.Change) hue.decode(Envelopes.state("hue", RUN, 5, "rooms/home",
            "{\"online\":true}", "null")).orElseThrow();

        assertThat(room.view()).isInstanceOf(SonosRoomView.class);
        assertThat(hueRoom.view()).isInstanceOf(HueGroupView.class);
    }

    @Test
    void anIntegerOfHundredsOfDigitsIsNotANumberTheAdapterCanUse() {
        String huge = "9".repeat(400);
        SonosRoomView room = sonosRoom("{\"online\":true,\"volume\":" + huge + "}", "null");
        HueGroupView group = hueGroup("{\"online\":true,\"on\":true,\"brightness\":" + huge + "}",
            "{\"lighting\":{\"brightness\":" + huge + "}}");
        HueGroupView plain = hueGroup("{\"online\":true,\"on\":true,\"brightness\":40}", "null");

        assertThat(room.reportedVolume()).isNull();
        assertThat(group.reportedBrightness()).isNull();
        assertThat(group.desiredBrightness()).isNull();
        assertThat(group.reportedOn()).isTrue();
        assertThat(plain.reportedBrightness()).isEqualTo(40.0);
    }

    @Test
    void aSonosRoomReadsEveryReportedAndDesiredField() {
        SonosRoomView view = sonosRoom("{\"online\":true,\"playback\":\"PLAYING\",\"volume\":20,"
            + "\"fixedVolume\":false,\"members\":[\"bed1\",\"lounge\"],\"track\":{\"title\":\"Song\","
            + "\"artist\":\"Band\"},\"streamTitle\":\"Radio\",\"favourite\":\"radio_one\",\"muted\":true}",
            "{\"volume\":{\"volume\":35},\"grouping\":{\"members\":[\"lounge\"]},\"mute\":{\"muted\":false}}");

        assertThat(view).isEqualTo(new SonosRoomView(true, false, "PLAYING", 20, false,
            List.of("bed1", "lounge"), "Song", "Band", "Radio", "radio_one", null, 35, List.of("lounge"), true, false));
    }

    @Test
    void aSonosRoomWithNothingPendingHasNoDesiredFields() {
        SonosRoomView view = sonosRoom(Envelopes.SONOS_PLAYING, "null");

        assertThat(view.desiredVolume()).isNull();
        assertThat(view.desiredMembers()).isNull();
        assertThat(view.reportedMembers()).containsExactly("lounge");
        assertThat(view.trackTitle()).isEqualTo("Song");
        assertThat(view.streamTitle()).isNull();
        assertThat(view.favourite()).isNull();
        assertThat(view.reportedMuted()).isFalse();
        assertThat(view.desiredMuted()).isNull();
    }

    @Test
    void aMuteThatIsNotABooleanIsUnknown() {
        SonosRoomView notBooleans = sonosRoom("{\"muted\":\"yes\"}", "{\"mute\":{\"muted\":1}}");
        assertThat(notBooleans.reportedMuted()).isNull();
        assertThat(notBooleans.desiredMuted()).isNull();
        SonosRoomView booleans = sonosRoom("{\"muted\":false}", "{\"mute\":{\"muted\":true}}");
        assertThat(booleans.reportedMuted()).isFalse();
        assertThat(booleans.desiredMuted()).isTrue();
        assertThat(sonosRoom("{}", "{\"mute\":null}").desiredMuted()).isNull();
    }

    @Test
    void membersThatAreNotAListOfStringsAreUnknown() {
        assertThat(sonosRoom("{\"members\":\"lounge\"}", "null").reportedMembers()).isNull();
        assertThat(sonosRoom("{\"members\":[\"lounge\",3]}", "null").reportedMembers()).isNull();
        assertThat(sonosRoom("{\"members\":[]}", "null").reportedMembers()).isEmpty();
        String tooMany = "[" + "\"a\",".repeat(64) + "\"b\"]";
        assertThat(sonosRoom("{\"members\":" + tooMany + "}", "null").reportedMembers()).isNull();
    }

    @Test
    void aFavouriteThatIsNotTextIsNone() {
        assertThat(sonosRoom("{\"favourite\":\"radio_one\"}", "null").favourite()).isEqualTo("radio_one");
        assertThat(sonosRoom("{\"favourite\":null}", "null").favourite()).isNull();
        assertThat(sonosRoom("{\"favourite\":7}", "null").favourite()).isNull();
        assertThat(sonosRoom("{\"favourite\":{\"key\":\"radio_one\"}}", "null").favourite()).isNull();
    }

    @Test
    void textFromADeviceIsCleanedAndBounded() {
        String title = "Song $(rm) \u202E" + "x".repeat(300);
        SonosRoomView view = sonosRoom("{\"track\":{\"title\":\"" + title + "\"}}", "null");

        assertThat(view.trackTitle()).doesNotContain("$(").doesNotContain("\u202E").hasSize(200);
        assertThat(sonosRoom("{\"track\":\"none\"}", "null").trackTitle()).isNull();
    }

    @Test
    void aSnapshotKeepsOnlyKnownKindsInTheOrderItListedThem() {
        String json = Envelopes.snapshot("hue", RUN, 3,
            Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null"),
            Envelopes.resource("zones/bed1", Envelopes.HUE_DARK, "null"),
            Envelopes.resource("bridge/home", Envelopes.HUE_HOME, "null"),
            Envelopes.resource("scenes/relax", "{}", "null"),
            Envelopes.resource("rooms/Bad-Key", "{}", "null"),
            Envelopes.resource("bridge/other", "{}", "null"),
            Envelopes.resource("lights/x", "{}", "null"),
            Envelopes.resource("nonsense", "{}", "null"));

        Envelope.Snapshot snapshot = (Envelope.Snapshot) hue.decode(json).orElseThrow();

        assertThat(snapshot.epoch()).isEqualTo(RUN);
        assertThat(snapshot.seq()).isEqualTo(3);
        assertThat(snapshot.views()).containsOnlyKeys("rooms/lounge", "zones/bed1", "bridge/home");
        assertThat(snapshot.unexpected()).isEmpty();
    }

    @Test
    void aSnapshotNamesTheResourcesWhoseReportedStateWasTheWrongShape() {
        String json = Envelopes.snapshot("hue", RUN, 3, Envelopes.resource("rooms/lounge", "[1]", "null"),
            Envelopes.resource("rooms/bed1", Envelopes.HUE_DARK, "null"));

        Envelope.Snapshot snapshot = (Envelope.Snapshot) hue.decode(json).orElseThrow();

        assertThat(snapshot.unexpected()).containsExactly("rooms/lounge");
        assertThat(snapshot.views().get("rooms/lounge")).isEqualTo(HueGroupView.UNKNOWN);
    }

    @Test
    void sonosKindsAreNotHuesKinds() {
        String json = Envelopes.snapshot("sonos", RUN, 3,
            Envelopes.resource("rooms/lounge", Envelopes.SONOS_PLAYING, "null"),
            Envelopes.resource("zones/bed1", "{}", "null"),
            Envelopes.resource("bridge/home", "{}", "null"),
            Envelopes.resource("household/home", Envelopes.SONOS_HOME, "null"),
            Envelopes.resource("household/other", "{}", "null"));

        Envelope.Snapshot snapshot = (Envelope.Snapshot) sonos.decode(json).orElseThrow();

        assertThat(snapshot.views()).containsOnlyKeys("rooms/lounge", "household/home");
    }

    @Test
    void aStateEventForAPathItDoesNotKeepHasNoView() {
        Envelope.Change change = (Envelope.Change) hue.decode(Envelopes.state("hue", RUN, 9, "scenes/relax", "{}",
            "null")).orElseThrow();

        assertThat(change.view()).isNull();
        assertThat(change.path()).isEqualTo("scenes/relax");
        assertThat(change.seq()).isEqualTo(9);
        assertThat(change.unexpectedShape()).isFalse();
    }

    @Test
    void aCommandEventReadsItsOutcome() {
        Cmd cmd = new Cmd("playpause", "failed", "deck", "urn:home-control:problem:device-offline",
            "2026-12-05T10:00:03.500Z");
        Envelope.CommandEvent event = (Envelope.CommandEvent) sonos.decode(Envelopes.command("sonos", RUN, 8,
            "rooms/lounge", cmd)).orElseThrow();

        assertThat(event.outcome()).isEqualTo(new CommandOutcome("rooms/lounge", "playpause", "failed",
            "urn:home-control:problem:device-offline", "deck", Instant.parse("2026-12-05T10:00:03.500Z")));
        assertThat(event.epoch()).isEqualTo(RUN);
        assertThat(event.seq()).isEqualTo(8);
    }

    @Test
    void aCommandEventWithMissingOrBadFieldsReadsNulls() {
        Envelope.CommandEvent bare = (Envelope.CommandEvent) hue.decode(Envelopes.envelope("command", "hue",
            "rooms/lounge", RUN, 2, "{\"finishedAt\":\"yesterday\"}")).orElseThrow();
        Envelope.CommandEvent noData = (Envelope.CommandEvent) hue.decode(Envelopes.envelope("command", "hue", null,
            RUN, 3, "null")).orElseThrow();

        assertThat(bare.outcome()).isEqualTo(new CommandOutcome("rooms/lounge", null, null, null, null, null));
        assertThat(noData.outcome()).isEqualTo(new CommandOutcome(null, null, null, null, null, null));
    }

    @Test
    void occurrencesAndNewerTypesAreOtherButStillOrdered() {
        Envelope occurrence = hue.decode(Envelopes.occurrence("hue", RUN, 4)).orElseThrow();
        Envelope newer = hue.decode(Envelopes.envelope("something-new", "hue", null, RUN, 5, "{}")).orElseThrow();

        assertThat(occurrence).isEqualTo(new Envelope.Other(RUN, 4));
        assertThat(newer).isEqualTo(new Envelope.Other(RUN, 5));
    }

    @Test
    void unknownFieldsAnywhereAreIgnored() {
        String json = "{\"type\":\"state\",\"extra\":1,\"service\":\"hue\",\"resource\":\"rooms/lounge\",\"seq\":2,"
            + "\"epoch\":\"run1\",\"data\":{\"reported\":{\"online\":true,\"newField\":[1]},\"desired\":null,"
            + "\"pendingCommandId\":null,\"more\":{}}}";

        Optional<Envelope> envelope = hue.decode(json);

        assertThat(envelope).isPresent();
        assertThat(((HueGroupView) ((Envelope.Change) envelope.orElseThrow()).view()).online()).isTrue();
    }

    @Test
    void aPayloadThatCannotBeReadDecodesToNothing() {
        assertThat(hue.decode("not json")).isEmpty();
        assertThat(hue.decode("[1,2]")).isEmpty();
        assertThat(hue.decode("\"text\"")).isEmpty();
        assertThat(hue.decode("{\"type\":\"state\",\"epoch\":\"run1\"}")).as("no seq").isEmpty();
        assertThat(hue.decode("{\"type\":\"state\",\"seq\":1}")).as("no epoch").isEmpty();
        assertThat(hue.decode("{\"type\":\"state\",\"seq\":1,\"epoch\":\"\"}")).as("empty epoch").isEmpty();
        assertThat(hue.decode("{\"type\":\"state\",\"seq\":\"1\",\"epoch\":\"run1\"}")).as("text seq").isEmpty();
        assertThat(hue.decode("{\"type\":\"state\",\"seq\":1.5,\"epoch\":\"run1\"}")).as("fractional seq").isEmpty();
        assertThat(hue.decode("{\"type\":\"state\",\"seq\":-1,\"epoch\":\"run1\"}")).as("negative seq").isEmpty();
        assertThat(hue.decode("{\"seq\":1,\"epoch\":\"run1\"}")).as("no type").isEmpty();
        assertThat(hue.decode("{\"type\":7,\"seq\":1,\"epoch\":\"run1\"}")).as("numeric type").isEmpty();
        assertThat(hue.decode("{\"type\":\"snapshot\",\"seq\":1,\"epoch\":\"run1\",\"data\":{}}"))
            .as("no resources").isEmpty();
        assertThat(hue.decode("{\"type\":\"state\",\"seq\":1,\"epoch\":\"run1\",\"data\":{}}"))
            .as("no resource path").isEmpty();
    }

    @Test
    void aSeqOfZeroIsAccepted() {
        assertThat(hue.decode("{\"type\":\"occurrence\",\"seq\":0,\"epoch\":\"run1\"}")).isPresent();
    }

    @Test
    void theReadLimitsRefuseADocumentNestedTooDeepOrTooLong() {
        String nested = "[".repeat(40) + "]".repeat(40);
        String deep = "{\"type\":\"occurrence\",\"seq\":1,\"epoch\":\"run1\",\"data\":" + nested + "}";
        String longText = "{\"type\":\"occurrence\",\"seq\":1,\"epoch\":\"run1\",\"data\":\"" + "x".repeat(1_100_000)
            + "\"}";

        assertThat(hue.decode(deep)).isEmpty();
        assertThat(hue.decode(longText)).isEmpty();
    }
    @Test
    void aVolumeThatIsNotAnIntegerInRangeIsUnknownAndNeverAnError() {
        String[] unusable = {"3.7", "3000000000", "-3000000000", "1e400", "123456789012345678901234567890"};
        for (String volume : unusable) {
            SonosRoomView view = sonosRoom("{\"online\":true,\"volume\":" + volume + ",\"playback\":\"PLAYING\"}",
                "null");

            assertThat(view.reportedVolume()).as(volume).isNull();
            assertThat(view.online()).as(volume).isTrue();
            assertThat(view.playback()).as(volume).isEqualTo("PLAYING");
        }
        assertThat(sonosRoom("{\"online\":true,\"volume\":20}", "null").reportedVolume()).isEqualTo(20);
    }

    @Test
    void aBrightnessThatIsNotFiniteIsUnknownAndNeverAnError() {
        assertThat(hueGroup("{\"online\":true,\"brightness\":1e400}", "null").reportedBrightness()).isNull();
        assertThat(hueGroup("{\"online\":true,\"brightness\":12}", "null").reportedBrightness()).isEqualTo(12.0);
    }

    @Test
    void aSequenceBeyondTheLongRangeIsUnreadableNotAnError() {
        for (String seq : new String[] {"9223372036854775808", "1e400", "99999999999999999999999", "1.5", "-1"}) {
            String raw = "{\"type\":\"occurrence\",\"service\":\"hue\",\"seq\":" + seq
                + ",\"epoch\":\"run1\",\"data\":{}}";

            assertThat(hue.decode(raw)).as(seq).isEmpty();
        }
        String largest = "{\"type\":\"occurrence\",\"service\":\"hue\",\"seq\":9223372036854775807,"
            + "\"epoch\":\"run1\",\"data\":{}}";
        assertThat(hue.decode(largest)).contains(new Envelope.Other("run1", Long.MAX_VALUE));
    }

    @Test
    void anEmptyEpochAndAZeroSequenceAreTheEdgesOfAValidEnvelope() {
        String emptyEpoch = "{\"type\":\"occurrence\",\"seq\":1,\"epoch\":\"\",\"data\":{}}";
        String zero = "{\"type\":\"occurrence\",\"seq\":0,\"epoch\":\"run1\",\"data\":{}}";
        String below = "{\"type\":\"occurrence\",\"seq\":-1,\"epoch\":\"run1\",\"data\":{}}";

        assertThat(hue.decode(emptyEpoch)).isEmpty();
        assertThat(hue.decode(zero)).contains(new Envelope.Other("run1", 0));
        assertThat(hue.decode(below)).isEmpty();
    }

    @Test
    void everyRequiredFieldIsRequiredOnItsOwn() {
        String[] unreadable = {
            "{\"type\":\"occurrence\",\"seq\":1}",
            "{\"type\":\"occurrence\",\"seq\":1,\"epoch\":5}",
            "{\"type\":\"occurrence\",\"seq\":1,\"epoch\":\"\"}",
            "{\"type\":\"occurrence\",\"epoch\":\"run1\"}",
            "{\"type\":\"occurrence\",\"seq\":\"1\",\"epoch\":\"run1\"}",
            "{\"type\":\"occurrence\",\"seq\":1.5,\"epoch\":\"run1\"}",
            "{\"seq\":1,\"epoch\":\"run1\"}",
            "{\"type\":5,\"seq\":1,\"epoch\":\"run1\"}",
            "[{\"type\":\"occurrence\",\"seq\":1,\"epoch\":\"run1\"}]",
            "\"text\"", "null", "42", "", "{"};

        for (String payload : unreadable) {
            assertThat(hue.decode(payload)).as(payload).isEmpty();
        }
        assertThat(hue.decode("{\"type\":\"occurrence\",\"seq\":1,\"epoch\":\"run1\"}"))
            .contains(new Envelope.Other("run1", 1));
    }

    @Test
    void aStateEventNeedsAResourceThatIsText() {
        assertThat(hue.decode("{\"type\":\"state\",\"seq\":1,\"epoch\":\"run1\",\"data\":{}}")).isEmpty();
        assertThat(hue.decode("{\"type\":\"state\",\"resource\":7,\"seq\":1,\"epoch\":\"run1\",\"data\":{}}"))
            .isEmpty();
    }

    private Envelope.Change hueChange(String path, String data) {
        return (Envelope.Change) hue.decode(Envelopes.envelope("state", "hue", path, RUN, 1, data)).orElseThrow();
    }

    private Envelope.Change sonosChange(String path, String data) {
        return (Envelope.Change) sonos.decode(Envelopes.envelope("state", "sonos", path, RUN, 1, data))
            .orElseThrow();
    }

    @Test
    void onlyThePathsTheDeckKnowGetAView() {
        String data = Envelopes.stateJson("{\"online\":true}", "null");

        for (String path : new String[] {"/lounge", "lounge", "rooms/", "rooms/BAD", "rooms/a-b", "lights/lounge",
            "bridge/other", "household/home", "bridge/", "rooms"}) {
            assertThat(hueChange(path, data).view()).as("hue " + path).isNull();
        }
        for (String path : new String[] {"rooms/lounge", "zones/bed1", "bridge/home"}) {
            assertThat(hueChange(path, data).view()).as("hue " + path).isNotNull();
        }
        for (String path : new String[] {"/lounge", "zones/bed1", "bridge/home", "household/other", "rooms/BAD",
            "household/"}) {
            assertThat(sonosChange(path, data).view()).as("sonos " + path).isNull();
        }
        for (String path : new String[] {"rooms/lounge", "household/home"}) {
            assertThat(sonosChange(path, data).view()).as("sonos " + path).isNotNull();
        }
    }

    @Test
    void aShapeIsUnexpectedUnlessTheStateIsAnObjectWhoseReportedIsAnObjectNullOrAbsent() {
        for (String data : new String[] {"\"text\"", "5", "[]", "{\"reported\":5}", "{\"reported\":[]}",
            "{\"reported\":\"text\"}", "{\"reported\":true}"}) {
            assertThat(hueChange("rooms/lounge", data).unexpectedShape()).as(data).isTrue();
            assertThat(hueChange("rooms/lounge", data).view()).as(data).isNotNull();
        }
        for (String data : new String[] {"{}", "{\"reported\":null}", "{\"reported\":{}}",
            "{\"reported\":{\"online\":true}}"}) {
            assertThat(hueChange("rooms/lounge", data).unexpectedShape()).as(data).isFalse();
        }
    }

    @Test
    void aMemberListIsKeptUpToSixtyFourAndUnknownBeyond() {
        String sixtyFour = "[" + "\"a\",".repeat(63) + "\"a\"]";
        String sixtyFive = "[" + "\"a\",".repeat(64) + "\"a\"]";

        assertThat(sonosRoom("{\"members\":" + sixtyFour + "}", "null").reportedMembers()).hasSize(64);
        assertThat(sonosRoom("{\"members\":" + sixtyFive + "}", "null").reportedMembers()).isNull();
        assertThat(sonosRoom("{\"members\":[\"a\",5]}", "null").reportedMembers()).isNull();
        assertThat(sonosRoom("{\"members\":\"a\"}", "null").reportedMembers()).isNull();
    }

    @Test
    void aDesiredGroupingIsKeptAndCopied() {
        SonosRoomView view = sonosRoom("{\"online\":true}", "{\"grouping\":{\"members\":[\"lounge\",\"bed1\"]},"
            + "\"volume\":{\"volume\":12}}");

        assertThat(view.desiredMembers()).containsExactly("lounge", "bed1");
        assertThat(view.desiredVolume()).isEqualTo(12);
        assertThat(sonosRoom("{}", "null").desiredMembers()).isNull();
    }
}
