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
    void aSonosRoomReadsEveryReportedAndDesiredField() {
        SonosRoomView view = sonosRoom("{\"online\":true,\"playback\":\"PLAYING\",\"volume\":20,"
            + "\"fixedVolume\":false,\"members\":[\"bed1\",\"lounge\"],\"track\":{\"title\":\"Song\","
            + "\"artist\":\"Band\"},\"streamTitle\":\"Radio\"}",
            "{\"volume\":{\"volume\":35},\"grouping\":{\"members\":[\"lounge\"]}}");

        assertThat(view).isEqualTo(new SonosRoomView(true, false, "PLAYING", 20, false,
            List.of("bed1", "lounge"), "Song", "Band", "Radio", 35, List.of("lounge")));
    }

    @Test
    void aSonosRoomWithNothingPendingHasNoDesiredFields() {
        SonosRoomView view = sonosRoom(Envelopes.SONOS_PLAYING, "null");

        assertThat(view.desiredVolume()).isNull();
        assertThat(view.desiredMembers()).isNull();
        assertThat(view.reportedMembers()).containsExactly("lounge");
        assertThat(view.trackTitle()).isEqualTo("Song");
        assertThat(view.streamTitle()).isNull();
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
    void textFromADeviceIsCleanedAndBounded() {
        String title = "Song $(rm) ‮" + "x".repeat(300);
        SonosRoomView view = sonosRoom("{\"track\":{\"title\":\"" + title + "\"}}", "null");

        assertThat(view.trackTitle()).doesNotContain("$(").doesNotContain("‮").hasSize(200);
        assertThat(sonosRoom("{\"track\":\"none\"}", "null").trackTitle()).isNull();
    }

    @Test
    void aSnapshotKeepsOnlyKnownKindsInTheOrderItListedThem() {
        String json = Envelopes.snapshot("hue", RUN, 3,
            Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null"),
            Envelopes.resource("zones/desk", Envelopes.HUE_DARK, "null"),
            Envelopes.resource("bridge/home", Envelopes.HUE_HOME, "null"),
            Envelopes.resource("scenes/relax", "{}", "null"),
            Envelopes.resource("rooms/Bad-Key", "{}", "null"),
            Envelopes.resource("bridge/other", "{}", "null"),
            Envelopes.resource("lights/x", "{}", "null"),
            Envelopes.resource("nonsense", "{}", "null"));

        Envelope.Snapshot snapshot = (Envelope.Snapshot) hue.decode(json).orElseThrow();

        assertThat(snapshot.epoch()).isEqualTo(RUN);
        assertThat(snapshot.seq()).isEqualTo(3);
        assertThat(snapshot.views()).containsOnlyKeys("rooms/lounge", "zones/desk", "bridge/home");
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
            Envelopes.resource("zones/desk", "{}", "null"),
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
}
