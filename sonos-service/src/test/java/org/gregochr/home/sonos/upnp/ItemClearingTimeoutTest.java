package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;

/** The clearing of an item's earlier tracks, when it runs out of time. */
class ItemClearingTimeoutTest {

    private static final PlayerId PLAYER = CallsHarness.PLAYER;
    private static final String PLAYLIST = "pl.00000000000000000000000000000000";

    /**
     * The calls are stubbed: a real exchange times out only on real time, and a deadline short enough for a test can
     * end before a loaded speaker has seen the request.
     */
    @Test
    void aClearingThatTimesOutIsLoggedAndThePlayStillSucceeds() {
        SonosCalls stubbed = mock(SonosCalls.class);
        ItemQueueCalls stubbedQueue = mock(ItemQueueCalls.class);
        ItemTarget target = new ItemTarget(
            new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST, PLAYLIST), "Dinner");
        SpeakerItem entry = SpeakerItem.of(target.item());
        Deadline deadline = Deadline.after(Ticker.system(), Duration.ofDays(1));
        Deadlines deadlines = Deadlines.fixed(deadline);
        String queue = "x-rincon-queue:" + PLAYER.uuid() + "#0";
        when(stubbedQueue.add(PLAYER, entry.uri(), DidlWriter.item(entry, target.title()), deadline))
            .thenReturn(new CallResult.Ok<>(new AddedTracks(7, 3)));
        when(stubbed.setUri(PLAYER, queue, "", deadline)).thenReturn(new CallResult.Ok<>(null));
        when(stubbed.seek(PLAYER, 7, deadline)).thenReturn(new CallResult.Ok<>(null));
        when(stubbed.play(PLAYER, deadline)).thenReturn(new CallResult.Ok<>(null));
        when(stubbedQueue.removeTracks(PLAYER, 1, 6, deadline))
            .thenReturn(new CallResult.TimedOut<>(Step.REMOVE_TRACKS, false));

        try (LogCapture log = new LogCapture(ItemPlays.class)) {
            assertThat(new ItemPlays(stubbed, stubbedQueue, bound -> 0).play(PLAYER, target, deadlines, deadlines))
                .isEqualTo(new CallResult.Ok<Void>(null));

            assertThat(log.messages()).singleElement().asString().contains("not cleared").contains("timed-out");
        }
        verify(stubbedQueue).removeTracks(PLAYER, 1, 6, deadline);
    }
}
