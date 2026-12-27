package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.Test;

/** The longer limit of the adding of an item to the queue, and of nothing else. */
class ItemAddLimitTest {

    /**
     * With a client limit of one nanosecond, an item's add still gets through on its own limit, and the call after it,
     * which has none of its own, times out; a favourite's add keeps the client's.
     */
    @Test
    void onlyAnItemsAddHasALimitLongerThanTheClients() {
        try (CallsHarness harness = new CallsHarness();
            SpeakerClient quick = new SpeakerClient(Ticker.system(), TestPatience.SOCKET,
                Duration.ofNanos(1), 1_000_000)) {
            FakeSpeaker speaker = harness.speaker();
            speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport",
                "<FirstTrackNumberEnqueued>1</FirstTrackNumberEnqueued><NumTracksAdded>1</NumTracksAdded>"));
            SonosCalls impatient = new SonosCalls(quick, player -> Optional.of(speaker.address()),
                new ZoneGroupStateParser(SpeakerEndpointPolicy.production()), new TransportStates());
            Deadlines later = Deadlines.fixed(harness.later());

            assertThat(impatient.playItem(CallsHarness.PLAYER, item(), later, later))
                .isEqualTo(new CallResult.TimedOut<Void>(Step.SET_URI, true));
            assertThat(impatient.addToQueue(CallsHarness.PLAYER, "x-test:a", "", harness.later()))
                .isEqualTo(new CallResult.TimedOut<Integer>(Step.ADD_TO_QUEUE, true));
        }
    }

    private static ItemTarget item() {
        return new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1"), "");
    }

    @Test
    void theLimitOfAnItemsAddIsFifteenSecondsAndNoOtherActionHasOne() {
        assertThat(Action.ADD_ITEM_TO_QUEUE.limit()).contains(Duration.ofSeconds(15));
        assertThat(Stream.of(Action.values()).filter(action -> action.limit().isPresent()))
            .containsExactly(Action.ADD_ITEM_TO_QUEUE);
        assertThat(Action.ADD_ITEM_TO_QUEUE.idempotent()).isFalse();
        assertThat(Action.REMOVE_TRACK_RANGE.idempotent()).isFalse();
    }
}
