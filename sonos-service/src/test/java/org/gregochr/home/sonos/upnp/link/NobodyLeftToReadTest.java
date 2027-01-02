package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.WatchingReports;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * With eventing off, what the household says of itself is heard only while there is a speaker to read it from
 * (ADR-0045).
 */
class NobodyLeftToReadTest {

    private static final List<String> ALL = List.of("playersFound", "unresolved", "lounge coordinator",
        "lounge members", "kitchen coordinator", "kitchen members", "office coordinator", "office members");

    private NobodyLeftRig rig = new NobodyLeftRig();

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void withoutEventingThatEventsAreSilentIsKnownAndNotGuessed() {
        assertThat(rig.home().eventsSilent()).isTrue();
        assertThat(rig.home().unknown().names()).doesNotContain("eventsSilent");
    }

    @Test
    void theAnchorGoingWhileAnotherAnswersLosesNothingOfTheHousehold() {
        long asked = rig.groupingAsks(rig.numbers.get(1)) + rig.groupingAsks(rig.numbers.get(2));

        rig.goes(rig.numbers.get(0));

        assertThat(rig.groupingAsks(rig.numbers.get(1)) + rig.groupingAsks(rig.numbers.get(2)))
            .as("another became the anchor, so the first was seen to go").isGreaterThan(asked);
        assertThat(rig.named()).isEmpty();
        assertThat(rig.household).isEmpty();
    }

    @Test
    void theLastSpeakerGoingLosesTheHouseholdOnceAndKeepsItsValues() {
        List<Object> before = rig.values();
        rig.goes(rig.numbers.get(0));
        rig.goes(rig.numbers.get(1));
        assertThat(rig.named()).isEmpty();

        rig.goes(rig.numbers.get(2));

        assertThat(rig.named()).containsExactlyElementsOf(ALL);
        assertThat(rig.values()).isEqualTo(before);
        assertThat(rig.household).singleElement().satisfies(loss -> {
            assertThat(loss.topology()).isTrue();
            assertThat(loss.favourites()).isTrue();
            assertThat(loss.players()).as("told with what the last speaker alone could say").hasSize(2);
        });
    }

    @Test
    void aSpeakerThatComesBackAndIsReadGivesTheHouseholdBack() {
        rig.numbers.forEach(rig::goes);
        assertThat(rig.named()).containsExactlyElementsOf(ALL);

        rig.comesBack(rig.numbers.get(2));

        assertThat(rig.named()).isEmpty();
    }

    @Test
    void theLastSpeakerRefusingLosesTheHouseholdAsOneGoingDoes() {
        rig.goes(rig.numbers.get(0));
        rig.goes(rig.numbers.get(1));

        rig.refuses(rig.numbers.get(2));

        assertThat(rig.named()).containsExactlyElementsOf(ALL);
    }

    @Test
    void aReadOfTheGroupingBegunBeforeTheLossRestoresNothing() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        int last = rig.numbers.get(2);
        rig.goes(rig.numbers.get(0));
        rig.goes(rig.numbers.get(1));
        long asked = rig.groupingAsks(last);
        // the answer no longer names the anchor, so that it can be seen to have been taken
        Map<Integer, Integer> ports = Map.of(1, rig.speaker(1).address().getPort(), 2,
            rig.speaker(2).address().getPort(), 3, rig.speaker(3).address().getPort());
        rig.speaker(last).once("GetZoneGroupState", new FakeSpeaker.Held(gate, new FakeSpeaker.Answer(200,
            ZoneXml.answer(ports, rig.numbers.get(1), last))));
        Thread reading = Thread.ofPlatform().start(() -> rig.link.transport()
            .refresh(FakeIds.player(last), EventService.ZONE_GROUP_TOPOLOGY));
        WatchingReports.awaitTrue("the read is at the speaker", () -> rig.groupingAsks(last) > asked);

        rig.goes(last);
        assertThat(rig.named()).containsExactlyElementsOf(ALL);
        gate.countDown();
        reading.join(TestPatience.NETWORK.toMillis());

        assertThat(reading.isAlive()).isFalse();
        assertThat(rig.home().playersFound()).as("the late answer was taken").isEqualTo(2);
        // the anchor's room has gone with it; what is left of the household is named still
        assertThat(rig.home().unknown().names()).contains("playersFound", "unresolved");
        assertThat(rig.room(List.of("lounge", "kitchen", "office").get(last - 1)).unknown().names())
            .contains("coordinator", "members");
    }

    /**
     * The read's answer is out of date by the time it comes: the speaker has refused a check claimed after it was
     * asked, and was offline already, so no loss is counted.
     */
    @Test
    void aReadAnsweredAfterALaterCheckWasRefusedRestoresNothing() throws Exception {
        aLateAnswerRestoresNothing(1, 2, 3);
    }

    @Test
    void aReadAnsweredByAPlayerThatNamesOnlyOfflineOnesRestoresNothing() throws Exception {
        aLateAnswerRestoresNothing(2, 3);
    }

    private void aLateAnswerRestoresNothing(int... naming) throws Exception {
        rig.numbers.forEach(rig::goes);
        assertThat(rig.named()).containsExactlyElementsOf(ALL);
        CountDownLatch gate = new CountDownLatch(1);
        long asked = rig.groupingAsks(1);
        Map<Integer, Integer> ports = Map.of(1, rig.speaker(1).address().getPort(), 2,
            rig.speaker(2).address().getPort(), 3, rig.speaker(3).address().getPort());
        rig.speaker(1).once("GetZoneGroupState",
            new FakeSpeaker.Held(gate, new FakeSpeaker.Answer(200, ZoneXml.answer(ports, naming))));
        Thread reading = Thread.ofPlatform().start(() -> rig.link.transport()
            .refresh(FakeIds.player(1), EventService.ZONE_GROUP_TOPOLOGY));
        WatchingReports.awaitTrue("the read is at the speaker", () -> rig.groupingAsks(1) > asked);

        rig.pass(Duration.ofSeconds(90));
        gate.countDown();
        reading.join(TestPatience.NETWORK.toMillis());

        assertThat(reading.isAlive()).isFalse();
        assertThat(rig.home().playersFound()).as("the late answer was taken").isEqualTo(naming.length);
        assertThat(rig.home().unknown().names()).contains("playersFound", "unresolved");

        // one that the topology still names, whose own answer names all three again
        rig.comesBack(naming[0]);
        assertThat(rig.named()).isEmpty();
    }

    /** Each call of the read is under way while a check claimed later is refused, so each answer is out of date. */
    @Test
    void aLateReadOfASpeakersSoundStandsByNothingOfIt() throws Exception {
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put("GetVolume", Fixtures.text("soap/volume.xml")
            .replaceAll("<CurrentVolume>\\d+<", "<CurrentVolume>33<"));
        answers.put("GetMute", Fixtures.text("soap/mute.xml"));
        answers.put("GetOutputFixed", Fixtures.text("soap/output-fixed.xml"));

        aLateReadStandsByNothing(EventService.RENDERING_CONTROL, answers, List.of("volume", "muted", "fixedVolume"),
            room -> assertThat(room.volume()).as("shown as read").isEqualTo(33));
    }

    @Test
    void aLateReadOfWhatASpeakerPlaysStandsByNothingOfIt() throws Exception {
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        answers.put("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>x-rincon-queue:RINCON_00000000000101400#0</CurrentURI>"
                + "<CurrentURIMetaData></CurrentURIMetaData>"));
        answers.put("GetPositionInfo", Fixtures.text("soap/position-info.xml"));

        aLateReadStandsByNothing(EventService.AV_TRANSPORT, answers, List.of("playback", "source"),
            room -> assertThat(room.playback()).as("shown as read").isEqualTo("PLAYING"));
    }

    private void aLateReadStandsByNothing(EventService service, Map<String, String> answers, List<String> members,
            Consumer<RoomState> shown) throws Exception {
        // one deadline covers all of a read's calls, and a check comes to the speaker between each: a long one
        rig.close();
        rig = new NobodyLeftRig(found -> found.numbers.forEach(found::answers), TestTimings.of(Duration.ofMinutes(5),
            Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(5)));
        int number = rig.numbers.get(1);
        String key = List.of("lounge", "kitchen", "office").get(number - 1);
        rig.goes(number);
        List<String> actions = new ArrayList<>(answers.keySet());
        List<CountDownLatch> gates = actions.stream().map(action -> new CountDownLatch(1)).toList();
        hold(number, actions.get(0), gates.get(0), answers);
        long asked = asks(number, actions.get(0));
        Thread reading = Thread.ofPlatform()
            .start(() -> rig.link.transport().refresh(FakeIds.player(number), service));
        WatchingReports.awaitTrue("the read is at the speaker", () -> asks(number, actions.get(0)) > asked);

        for (int call = 0; call < actions.size(); call++) {
            rig.pass(Duration.ofSeconds(90));
            if (call + 1 < actions.size()) {
                String next = actions.get(call + 1);
                long before = asks(number, next);
                hold(number, next, gates.get(call + 1), answers);
                gates.get(call).countDown();
                WatchingReports.awaitTrue("the read is at its next call", () -> asks(number, next) > before);
            } else {
                gates.get(call).countDown();
            }
        }
        reading.join(TestPatience.NETWORK.toMillis());

        assertThat(reading.isAlive()).isFalse();
        assertThat(rig.room(key).online()).isFalse();
        assertThat(rig.room(key).unknown().names()).containsAll(members);
        shown.accept(rig.room(key));

        rig.comesBack(number);
        assertThat(rig.room(key).unknown().names()).doesNotContainAnyElementsOf(members);
    }

    private void hold(int number, String action, CountDownLatch gate, Map<String, String> answers) {
        rig.speaker(number).once(action,
            new FakeSpeaker.Held(gate, new FakeSpeaker.Answer(200, answers.get(action))));
    }

    private long asks(int number, String action) {
        return rig.speaker(number).requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#" + action + "\""))
            .count();
    }
}
