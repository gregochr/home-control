package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.random.RandomGenerator;

import org.gregochr.home.deck.companion.Pusher;
import org.gregochr.home.deck.companion.PusherSettings;
import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.VariableFeed;
import org.gregochr.home.deck.deck.VariableNames;
import org.gregochr.home.deck.events.LinkState;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanion;
import org.gregochr.home.deck.testing.Layouts;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.platform.web.DeviceStatusProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The start and stop order of the pusher and the feed, and the health component that adds Companion. */
@Tag("spring")
class VariableLifecycleTest {

    private final DeckLayout layout = Layouts.sample();
    private final FakeCompanion companion = new FakeCompanion();
    private final ManualScheduler feedScheduler = new ManualScheduler();
    private final EnumMap<ServiceName, LinkState> links = new EnumMap<>(ServiceName.class);
    private final Pusher pusher = new Pusher(new HashSet<>(VariableNames.all(layout)), companion,
        PusherSettings.defaults(layout.resyncPeriod()), new Pusher.Environment(System::nanoTime, new ClockWaiter(),
            RandomGenerator.getDefault(), new ManualScheduler(), new LivenessRegistry()));
    private final VariableFeed feed;
    private final VariableLifecycle lifecycle;

    VariableLifecycleTest() {
        for (ServiceName service : ServiceName.values()) {
            links.put(service, LinkState.OFFLINE);
        }
        feed = new VariableFeed(layout, service -> new Mirror(service, 1_000, changed -> { }), links::get,
            pusher::offer, new VariableFeed.Environment(Clock.systemUTC(), System::nanoTime, feedScheduler));
        lifecycle = new VariableLifecycle(pusher, feed);
    }

    @Test
    void itStopsAfterTheStreamsAndBeforeTheWebServer() {
        assertThat(lifecycle.getPhase()).as("the streams' phase is Integer.MAX_VALUE: they stop first")
            .isEqualTo(Integer.MAX_VALUE - 2);
    }

    @Test
    void startingStartsThePusherAndTheFeedAndTheFeedsFirstOfferIsSent() {
        assertThat(lifecycle.isRunning()).isFalse();

        lifecycle.start();

        assertThat(lifecycle.isRunning()).isTrue();
        Eventually.await("the first offer to be pushed", () -> companion.pushed().contains("hue_link=offline"));
        assertThat(feedScheduler.pendingTasks()).as("the feed's two ticks are scheduled").isEqualTo(2);
        lifecycle.stop();
    }

    @Test
    void startingTwiceChangesNothing() {
        lifecycle.start();

        lifecycle.start();

        assertThat(feedScheduler.pendingTasks()).isEqualTo(2);
        lifecycle.stop();
    }

    @Test
    void stoppingStopsTheFeedFirstThenPushesBothLinksAsOfflineAndEndsTheWorker() {
        links.put(ServiceName.HUE, LinkState.OK);
        links.put(ServiceName.SONOS, LinkState.OK);
        lifecycle.start();
        Eventually.await("the links to be pushed as ok", () -> companion.pushed().contains("hue_link=ok")
            && companion.pushed().contains("sonos_link=ok"));

        lifecycle.stop();

        assertThat(lifecycle.isRunning()).isFalse();
        assertThat(feedScheduler.pendingTasks()).isZero();
        Map<String, String> last = new LinkedHashMap<>();
        companion.pushed().forEach(push -> last.put(push.substring(0, push.indexOf('=')),
            push.substring(push.indexOf('=') + 1)));
        assertThat(last).containsEntry("hue_link", "offline").containsEntry("sonos_link", "offline");
    }

    @Test
    void stoppingTwiceOrBeforeStartingDoesNothing() {
        lifecycle.stop();
        assertThat(companion.calls()).isEmpty();

        lifecycle.start();
        lifecycle.stop();
        int calls = companion.calls().size();
        lifecycle.stop();

        assertThat(companion.calls()).hasSize(calls);
    }

    @Test
    void theStatusAddsCompanionToWhatTheStreamsReportWithoutChangingIt() {
        Map<String, Object> streams = Map.of("hue", Map.of("link", "ok"));
        DeviceStatusProvider streamsStatus = () -> streams;
        CompanionStatus status = new CompanionStatus(streamsStatus, pusher);

        Map<String, Object> devices = status.devices();

        assertThat(devices).containsKeys("hue", CompanionStatus.COMPANION);
        assertThat(devices.get(CompanionStatus.COMPANION)).isEqualTo(pusher.report());
        assertThat(streams).as("the streams' own map is untouched").containsOnlyKeys("hue");
        assertThat(CompanionStatus.COMPANION).isEqualTo("companion");
    }
}
